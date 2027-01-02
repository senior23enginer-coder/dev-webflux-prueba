# VidaCruz · Triage y Asistente Clínico

Prueba técnica Senior / Arquitecto WebFlux. El backend registra y clasifica pacientes, vigila el SLA de atención, alerta al equipo médico y permite consultar el corpus del enunciado. La [matriz de requisitos y aceptación](PROJECT-CONTEXT.md) recoge el PDF y el correo formal de la prueba.

## Ejecución local

Requisitos: Docker con Compose v2. Para compilar o probar fuera de contenedores, Java 21 y Maven 3.9. Para la prueba de caja negra, Python 3.

Copia `.env.example` a `.env` y define valores propios para `POSTGRES_PASSWORD` y `APP_API_KEY`. Para consultas reales configura `OPENAI_API_KEY` mediante el entorno o el archivo local ignorado por Git y ajusta `OPENAI_MODEL` si tu organización usa otro modelo. El modelo configurado por defecto es `gpt-5.4-mini`. Para la integración local con LLM simulado, define `APP_LLM_MODO=simulado` y `SPRING_AI_MODEL_CHAT=none`.

```sh
docker compose up -d --build --wait
```

El comando levanta PostgreSQL, Kafka, Redis y ambos servicios. Triage se publica en `localhost:8081` y Asistente en `localhost:8082`. Las sondas `/actuator/health/liveness` y `/actuator/health/readiness` permiten comprobar el arranque. El resto de rutas requiere la cabecera `X-API-Key` con el valor de `APP_API_KEY`.

| Componente | Dirección desde el equipo local | Función |
| --- | --- | --- |
| Triage | `http://localhost:8081` | Registro, clasificación, auditoría, reporte y alertas |
| Asistente Clínico | `http://localhost:8082` | Consulta de protocolos y conteo de pacientes activos |
| PostgreSQL | `localhost:5432` | Pacientes y auditoría |
| Kafka | `localhost:9092` | Eventos del tópico `triaje.eventos` |
| Redis | `localhost:6379` | Vista de pacientes activos por nivel |

Al iniciar por primera vez, Triage crea el esquema y el tópico Kafka. El Asistente carga los tres protocolos de referencia desde [protocols.json](assistant/src/main/resources/protocols.json). La base parte sin pacientes. Los datos de PostgreSQL, Kafka y Redis se conservan en volúmenes de Compose.

## Arquitectura

El repositorio Maven contiene dos aplicaciones desplegables, `triage/` y `assistant/`. El enunciado delega el diseño interno. Cada servicio organiza el código por puertos y adaptadores:

| Paquete | Responsabilidad |
| --- | --- |
| `domain` | Clasificación, estados y datos del paciente en Triage. Secciones del corpus en Asistente. |
| `application` | Casos de uso y puertos que definen las operaciones requeridas por el núcleo. Los errores se expresan sin códigos HTTP. |
| `adapter` | HTTP, tareas periódicas y Kafka como entradas. R2DBC, Kafka productor, Redis, el índice del corpus y Spring AI como salidas, según el servicio. |

Las clases de arranque ensamblan los puertos con Spring. El reporte SQL vive en el adaptador de PostgreSQL y la selección de GPT se interpreta en el adaptador del LLM antes de construir una respuesta clínica. `shared/` contiene el contrato de eventos y los controles HTTP compartidos. `tests/` verifica la integración, `docs/adr/` recoge las decisiones y `deploy/aks/` contiene los manifests.

Los identificadores Java y el Javadoc están en inglés. Las rutas, los campos JSON y los valores públicos de estado y clasificación conservan la nomenclatura del enunciado.

```mermaid
flowchart LR
    Cliente --> Triage["Triage · WebFlux"]
    Cliente --> Asistente["Asistente Clínico · WebFlux"]
    Triage -->|"R2DBC"| DB["PostgreSQL · pacientes y auditoría"]
    Triage -->|"outbox transaccional"| Kafka["Kafka · triaje.eventos"]
    Kafka --> Asistente
    Asistente -->|"proyección reactiva"| Redis
    Asistente --> Corpus["Corpus local · índice vectorial de términos"]
    Asistente -->|"Spring AI y Resilience4j"| GPT["API OpenAI · GPT"]
    Triage -->|"SSE autenticado"| Equipo["Equipo médico"]
```

- Triage persiste los cambios clínicos y la auditoría en una transacción reactiva. El scheduler de SLA revalida estado, bandera y vencimiento en PostgreSQL. La auditoría conserva los eventos pendientes de publicar.
- El Asistente aplica una proyección versionada en Redis. Considera activos los pacientes `REGISTRADO` y `EN_CONSULTA`. Triage y Asistente se integran mediante Kafka.
- Se usa Spring Boot 3, WebFlux, Project Reactor, Spring Data R2DBC, Spring Kafka, Redis reactivo, Spring AI, Resilience4j y Micrometer. El productor Kafka puede esperar metadatos de forma bloqueante, por lo que se ejecuta en `boundedElastic`; el consumidor acota `max.poll.records` y confirma tras persistir la proyección.

## APIs y decisiones de contrato

| Método y ruta | Contrato principal |
| --- | --- |
| `POST /triage/pacientes` | `nombreCompleto`, `edad`, `frecuenciaCardiaca`, `presionSistolica`, `presionDiastolica`, `spo2`, `temperatura`, `dolor`, `gcs`, `quejaPrincipal`. Devuelve `201` con ID, nivel, SLA, estado y fecha. |
| `GET /triage/pacientes/{id}` | Devuelve datos del registro, nivel, estado, SLA, flag `escalado` y `segundosEstadoActual`. Un paciente inexistente devuelve `404`. |
| `PATCH /triage/pacientes/{id}/estado` | Cuerpo `{"estado":"EN_CONSULTA"}` o `{"estado":"ALTA"}` según transición. Devuelve el detalle o `409` por transición inválida. |
| `GET /triage/reportes/operacion?desde=...&hasta=...` | Fechas ISO 8601 con offset. Devuelve horas UTC con registros del rango semiabierto `[desde,hasta)`, desglose por nivel, promedio y p95 continuo en minutos. Pacientes sin consulta cuentan para los totales y no aportan espera. Si una hora carece de consultas, su espera es `null`. |
| `GET /triage/alertas/escalamientos` | SSE autenticado. Emite ID estable, ID de paciente, nivel y hora. `Last-Event-ID` permite continuar desde el último evento recibido. |
| `POST /asistente/consulta` | Cuerpo `{"pregunta":"..."}`. Devuelve `respuesta` y `fuentes` con protocolo y sección. Si no hay coincidencia, devuelve el aviso y fuentes vacías. Si el proveedor falla o el circuito está abierto, devuelve `503`. |
| `GET /asistente/estado-urgencias` | Conteo global de activos por cada uno de los cinco niveles. La vista converge conforme Kafka entrega los eventos. |

Los errores de validación devuelven `400` e identifican el campo. Las quejas administrativas se comparan sin distinguir mayúsculas y tras recortar espacios exteriores, conservando los acentos. El nivel 5 se aplica al caso residual administrativo según E5. El SLA se fija al registrar y se considera vencido cuando el tiempo actual supera su fecha límite. El escalamiento no reinicia el tiempo en el estado clínico. El contrato del ejercicio no incluye sede.

### Postman

1. Importa la [colección Vidacruz](docs/postman/Vidacruz.postman_collection.json) y selecciona un entorno importado: [Azure](docs/postman/Vidacruz-azure.postman_environment.json) para la demostración o [Local](docs/postman/Vidacruz-local.postman_environment.json) para Docker Compose.
2. Pega en el valor local de `apiKey` la clave del entorno. En local, usa el valor de `APP_API_KEY` definido en `.env`. Para Azure, solicita la clave de la demostración por el canal de entrega. La colección aplica `X-API-Key` a todas las solicitudes.
3. En **Triage**, ejecuta **Registrar paciente**. Postman guarda `patientId` automáticamente para consultar el registro, pasarlo a consulta y darlo de alta. Usa datos ficticios. **Consultar reporte de operación** usa la última hora de forma predeterminada.
4. En **Asistente**, prueba el estado de urgencias y las consultas con y sin coincidencias. Abre **Alertas SSE** por separado. Para reanudar el flujo, copia el último ID recibido a `lastEventId`.

Los archivos de entorno del repositorio tienen `apiKey` en blanco y están listos para compartir. Conserva la clave como valor local de Postman.

### Swagger UI y OpenAPI

| Servicio | Swagger UI local | Swagger UI en Azure | Contrato OpenAPI |
| --- | --- | --- | --- |
| Triage | [localhost:8081](http://localhost:8081/triage/swagger-ui/index.html) | [Triage](https://vidacruzdemod613dd3e8.eastus2.cloudapp.azure.com/triage/swagger-ui/index.html) | [openapi.yaml](triage/src/main/resources/api-docs-contract/openapi.yaml) |
| Asistente | [localhost:8082](http://localhost:8082/asistente/swagger-ui/index.html) | [Asistente](https://vidacruzdemod613dd3e8.eastus2.cloudapp.azure.com/asistente/swagger-ui/index.html) | [openapi.yaml](assistant/src/main/resources/api-docs-contract/openapi.yaml) |

La documentación se abre sin clave. Para ejecutar una petición desde Swagger UI, pulsa **Authorize**, introduce la clave del entorno y usa **Try it out**. Swagger envía `X-API-Key` a la API del mismo origen. Para visualizar alertas SSE a medida que llegan, usa Postman o el ejemplo con `curl` incluido abajo.

## Recorrido de prueba

Los ejemplos usan PowerShell. Carga en `$env:APP_API_KEY` el mismo valor configurado en `.env`. Registra un paciente ficticio, conserva su ID y pásalo a consulta:

```powershell
$headers = @{ 'X-API-Key' = $env:APP_API_KEY }
$triage = 'http://localhost:8081'
$assistant = 'http://localhost:8082'
$patient = @{
    nombreCompleto = 'Paciente de prueba'
    edad = 30
    frecuenciaCardiaca = 72
    presionSistolica = 120
    presionDiastolica = 80
    spo2 = 98
    temperatura = 36.5
    dolor = 2
    gcs = 15
    quejaPrincipal = 'Herida por cortar'
} | ConvertTo-Json
$created = Invoke-RestMethod "$triage/triage/pacientes" -Method Post -Headers $headers `
    -ContentType 'application/json; charset=utf-8' -Body $patient
Invoke-RestMethod "$triage/triage/pacientes/$($created.id)" -Headers $headers
Invoke-RestMethod "$triage/triage/pacientes/$($created.id)/estado" -Method Patch -Headers $headers `
    -ContentType 'application/json' -Body '{"estado":"EN_CONSULTA"}'
Invoke-RestMethod "$assistant/asistente/estado-urgencias" -Headers $headers
```

El registro devuelve `NO_URGENTE` con un SLA predeterminado de 60 minutos. El paciente cuenta como activo en `REGISTRADO` y `EN_CONSULTA`. Para completar el recorrido, envía un segundo `PATCH` con `{"estado":"ALTA"}`. El conteo del Asistente se actualiza cuando consume el evento de Kafka.

Consulta el reporte de la última hora para examinar el total de registros, el promedio y el p95 de espera:

```powershell
$to = [DateTimeOffset]::UtcNow
$fromParam = [Uri]::EscapeDataString($to.AddHours(-1).ToString('o'))
$toParam = [Uri]::EscapeDataString($to.ToString('o'))
Invoke-RestMethod "$triage/triage/reportes/operacion?desde=$fromParam&hasta=$toParam" -Headers $headers
```

Consulta una pregunta del corpus. Revisa `fuentes` para comprobar el protocolo y la sección citados:

```powershell
$question = @{ pregunta = '¿Cuáles son las medidas iniciales ante una crisis hipertensiva?' } | ConvertTo-Json
Invoke-RestMethod "$assistant/asistente/consulta" -Method Post -Headers $headers `
    -ContentType 'application/json; charset=utf-8' -Body $question
```

El Asistente recupera secciones del corpus usando el tema y términos específicos. GPT selecciona entre las candidatas y la aplicación devuelve pasajes de las secciones elegidas con sus citas. Una pregunta sin evidencia pertinente devuelve el aviso de que no existe protocolo disponible y una lista `fuentes` vacía. [ADR del Asistente](docs/adr/002-rag.md)

Para escuchar alertas SSE mientras corre la prueba de escalamiento, abre otra terminal con `APP_API_KEY` configurada:

```powershell
curl.exe -N -H "X-API-Key: $env:APP_API_KEY" http://localhost:8081/triage/alertas/escalamientos
```

## Pruebas

```sh
mvn verify
```

Las pruebas de Maven cubren los casos E1–E6, límites, precedencia, las combinaciones de estados, citas para los tres protocolos, falta de coincidencia, rechazo de respuestas inválidas y circuito abierto.

Para correr toda la suite de integración en PowerShell, usa un entorno local de pruebas. Exporta en la terminal la misma `APP_API_KEY` configurada en `.env` y ejecuta:

```powershell
$env:APP_LLM_MODO = 'simulado'
$env:SPRING_AI_MODEL_CHAT = 'none'
$env:SLA_CRITICO = '1'
$env:PROBAR_SLA = '1'
docker compose up -d --build --wait
python tests/integration.py
```

La configuración reduce temporalmente el SLA crítico de los pacientes nuevos a un minuto y habilita la prueba de alerta y reconexión. Usa un entorno sin tráfico paralelo, dado que algunas aserciones comparan la proyección antes y después de registrar pacientes ficticios. La integración usa PostgreSQL, Kafka y Redis reales. Para volver a la configuración de uso, ejecuta el comando de arranque en una nueva terminal con los valores de `.env`.

## Operación y decisiones

- `docker compose ps` muestra el estado de los servicios. `docker compose logs -f triage assistant` sigue los logs de las dos aplicaciones.
- `docker compose exec redis redis-cli ping` verifica Redis. El siguiente comando inspecciona el tópico y sus particiones:

  ```sh
  docker compose exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:29092 --describe --topic triaje.eventos
  ```

- Probes en `/actuator/health/liveness` y `/actuator/health/readiness`. Micrometer publica `triage.clasificaciones` por nivel, `triage.escalamientos` y `asistente.llm.latencia` en `/actuator/metrics`. Los logs JSON correlacionan peticiones y eventos con `X-Correlation-Id`.
- [ADR 001 · Flujo Kafka y consistencia](docs/adr/001-kafka-event-flow.md)
- [ADR 002 · Recuperación verificable y modo degradado](docs/adr/002-rag.md)
- [ADR 003 · Alertas con SSE](docs/adr/003-escalation-alerts.md)

## Demostración en Azure

Triage y Asistente comparten la URL base [https://vidacruzdemod613dd3e8.eastus2.cloudapp.azure.com](https://vidacruzdemod613dd3e8.eastus2.cloudapp.azure.com). Usa los prefijos `/triage` y `/asistente` de los ejemplos y suministra la clave del entorno en `X-API-Key`. Solicita la clave por el canal de entrega y utiliza exclusivamente datos sintéticos para probar.

La demostración corre en AKS con PostgreSQL, Kafka y Redis persistentes y un gateway HTTPS. El Asistente usa el proveedor simulado en este entorno. Los [manifests y pasos de despliegue](deploy/aks/README.md) incluyen la configuración del workflow de GitHub Actions y el parámetro para habilitar GPT con una clave del proyecto.
