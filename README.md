# VidaCruz · Triage y Asistente Clínico

Prueba técnica Senior / Arquitecto WebFlux. El backend registra y clasifica pacientes, vigila el SLA de atención, alerta al equipo médico y permite consultar el corpus del enunciado. La [matriz de requisitos y aceptación](PROJECT-CONTEXT.md) recoge el PDF y el correo formal de la prueba.

## Ejecución local

Requisitos: Docker con Compose v2. Para compilar o probar fuera de contenedores, Java 21 y Maven 3.9. Para la prueba de caja negra, Python 3.

Copia `.env.example` a `.env` y define valores propios para `POSTGRES_PASSWORD` y `APP_API_KEY`. Para consultas reales configura `OPENAI_API_KEY` mediante el entorno o el archivo local ignorado por Git y ajusta `OPENAI_MODEL` si tu organización usa otro modelo. El modelo configurado por defecto es `gpt-5.4-mini`. Para la integración local con LLM simulado, define `APP_LLM_MODO=simulado` y `SPRING_AI_MODEL_CHAT=none`.

```sh
docker compose up -d --build --wait
```

El comando levanta PostgreSQL, Kafka, Redis y ambos servicios. Triage se publica en `localhost:8081` y Asistente en `localhost:8082`. Las sondas `/actuator/health/liveness` y `/actuator/health/readiness` permiten comprobar el arranque. El resto de rutas requiere la cabecera `X-API-Key` con el valor de `APP_API_KEY`.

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

Ejemplo de consulta con PowerShell, después de cargar la clave propia en `APP_API_KEY`:

```powershell
$headers = @{ 'X-API-Key' = $env:APP_API_KEY }
$consulta = @{ pregunta = '¿Cuándo se administra el primer antibiótico en sepsis?' } | ConvertTo-Json
Invoke-RestMethod http://localhost:8082/asistente/consulta -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body $consulta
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

- Probes en `/actuator/health/liveness` y `/actuator/health/readiness`. Micrometer publica `triage.clasificaciones` por nivel, `triage.escalamientos` y `asistente.llm.latencia` en `/actuator/metrics`. Los logs JSON correlacionan peticiones y eventos con `X-Correlation-Id`.
- [ADR 001 · Flujo Kafka y consistencia](docs/adr/001-kafka-event-flow.md)
- [ADR 002 · Recuperación verificable y modo degradado](docs/adr/002-rag.md)
- [ADR 003 · Alertas con SSE](docs/adr/003-escalation-alerts.md)

El despliegue en Azure y la URL pública de las APIs forman parte de la entrega final. El repositorio incluye la [base de Kubernetes para AKS](deploy/aks/README.md) y los pasos para configurar el entorno.
