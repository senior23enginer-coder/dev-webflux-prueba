# Contexto de implementación de la prueba Dev. WebFlux

Fuente única de requisitos: `enunciado-prueba-dev-webflux.pdf`, 8 páginas. Las referencias de página corresponden al orden del PDF. El documento está fechado el 29 de octubre de 2026, indica nivel Senior / Arquitecto y concede tres días. El inicio del plazo no figura en el PDF.

El correo formal confirma que se eval?an arquitectura de microservicios, programaci?n reactiva sin bloqueos en el event loop, integraci?n as?ncrona y resiliencia. Reitera Java con Spring Boot 3, WebFlux, Project Reactor, Kafka y R2DBC, as? como GitHub, README, pruebas unitarias y de integraci?n, Azure con manifests Kubernetes y al menos dos ADR.

## Alcance y estado

VidaCruz opera 12 salas de urgencias. El ejercicio busca uniformar la clasificación que hoy se hace manualmente, conservar el historial de atención y permitir que el personal médico consulte protocolos internos con respuestas sustentadas en sus fuentes. El alcance es backend, con APIs y eventos. El enunciado no pide frontend ni incorpora un identificador de sede al contrato.

Triage y Asistente están implementados y el repositorio se publicó en GitHub. Ambos servicios se verificaron con Docker Compose. El despliegue de Azure y la verificación de la URL pública siguen pendientes. Las propuestas y preguntas de este documento registran el análisis del enunciado. El README y los ADR describen la solución actual.

## Matriz funcional

| ID y página | Requisito del PDF | Evidencia de aceptación |
| --- | --- | --- |
| RF-01, pp. 1–2, 5 | `POST /triage/pacientes`. Recibe nombre completo, edad, frecuencia cardíaca, presión sistólica y diastólica, SpO₂, temperatura, dolor, GCS y queja principal. Valida los rangos y devuelve `400` con el campo inválido cuando corresponde. Clasifica por RN-01 y devuelve `id`, nivel, `slaMinutos`, estado `REGISTRADO` y `fechaRegistro` ISO 8601. Audita el registro por RN-04 y publica `paciente_registrado` en `triaje.eventos`. | Probar los seis ejemplos y los límites de los rangos. Verificar contrato HTTP, persistencia, registro de auditoría y evento. |
| RF-02, p. 2 | `PATCH /triage/pacientes/{id}/estado` con `{"estado":"..."}`. Transiciones válidas: `REGISTRADO → EN_CONSULTA`, `REGISTRADO → ALTA` y `EN_CONSULTA → ALTA`. Una transición inválida devuelve `409` descriptivo. Cada transición válida registra auditoría y publica `paciente_en_consulta` o `paciente_alta`. `GET /triage/pacientes/{id}` entrega los datos completos, estado actual, flags y tiempo en el estado actual. | Probar las tres transiciones, todas las combinaciones restantes entre estados y la lectura con tiempo y flag. Comprobar que un rechazo no produce cambios, auditoría ni eventos. |
| RF-03, pp. 2, 4 | Evaluar periódicamente a pacientes `REGISTRADO`. Al superar su SLA, persistir el flag `ESCALADO`, auditar y emitir `paciente_escalado`. Los cinco SLA y el intervalo de revisión se configuran en propiedades. El mecanismo de revisión queda a elección. | Ejecutar con SLA e intervalo reducidos. Verificar que el escalamiento ocurre una vez, incluso con revisiones concurrentes. Probar que `EN_CONSULTA` y `ALTA` quedan excluidos y que el estado clínico y el flag se registran por separado. |
| RF-04 A, pp. 2–3, 6–7 | `POST /asistente/consulta` con `{"pregunta":"..."}`. Devuelve `respuesta` y `fuentes`, con `protocolo` y `seccion` por fuente. Usa RAG sobre el corpus dado y cumple RN-05. Ante falta de evidencia pertinente, devuelve exclusivamente el aviso, sin contenido clínico. Si el proveedor LLM no está disponible, Resilience4j activa el modo degradado con `503` y mensaje claro. | Ejecutar las tres consultas de referencia, verificar que el texto esté respaldado por las secciones citadas, rechazar referencias inventadas y respuestas sin respaldo, y simular una caída del proveedor. |
| RF-04 B, pp. 3, 7 | `GET /asistente/estado-urgencias` cuenta por nivel a todos los pacientes cuyo estado es distinto de `ALTA`. El Asistente reconstruye y persiste esta vista en Redis o una base NoSQL a partir de `triaje.eventos`. Este flujo funciona mediante eventos, sin consultar la API de Triage. | Registrar pacientes, pasarlos a consulta y a alta y verificar conteos tras procesar los eventos. Probar que el escalamiento no cambia por sí mismo el conteo, y que reprocesar eventos o reiniciar el Asistente no duplica pacientes. |
| RF-05, p. 3 | `GET /triage/reportes/operacion?desde=...&hasta=...` con rango ISO 8601. Devuelve por hora total de registros, desglose por nivel, espera promedio y p95 en minutos desde el registro hasta la primera entrada a consulta. Usa SQL avanzado. Los agregados se calculan en la base de datos. | Validar varias horas, varios niveles, pacientes sin consulta y fechas en los límites con datos controlados. Revisar la consulta SQL y comparar promedio y p95 con valores calculados para esos datos. |
| RF-06, p. 3 | Alertar al equipo médico cuando un paciente es escalado. Canal, formato y tecnología son decisiones obligatorias del candidato. Se implementan y justifican en README o ADR, con sus supuestos. | Demostrar el recorrido completo desde el vencimiento hasta la recepción de la alerta por el destinatario previsto. Verificar que un nuevo intento de escalar al mismo paciente no crea otra alerta clínica. |

## Reglas de negocio

### RN-01 y RN-02 · Clasificación y SLA

Las condiciones de cada nivel son alternativas. Entre los niveles 1 a 3 prevalece el de mayor gravedad. La lectura que concilia las reglas de los niveles 4 y 5 con el ejemplo obligatorio E5 es clasificar primero el caso residual y asignarle nivel 5 si su queja es administrativa.

| Nivel | Nombre del PDF | Condiciones | SLA predeterminado |
| --- | --- | --- | --- |
| 1 | `CRITICO` | FC < 40, FC > 120, SpO₂ < 90, sistólica < 90 o GCS ≤ 8 | 5 min |
| 2 | `URGENTE` | SpO₂ de 90 a 93, sistólica de 90 a 100, temperatura ≥ 38.5 °C o GCS de 9 a 13 | 10 min |
| 3 | `URGENTE_2` | FC de 90 a 120, temperatura ≥ 38.0 y < 38.5 °C o dolor ≥ 7 | 30 min |
| 4 | `NO_URGENTE` | Caso residual tras evaluar los niveles 1–3, con la especialización del nivel 5 | 60 min |
| 5 | `NO_URGENTE_2` | Caso residual con una queja de la lista administrativa | 120 min |

Quejas administrativas de la p. 6: `documentos`, `recolección de resultados`, `renovación de recetario`, `vacunación` y `seguimiento`. El caso E5 capitaliza la primera palabra de su queja, mientras que la lista la escribe en minúscula. El SLA mide desde el registro hasta la entrada en consulta.

### RN-03 a RN-05 · Escalamiento, auditoría y RAG

| ID y página | Regla | Qué verificar |
| --- | --- | --- |
| RN-03, p. 4 | Un único escalamiento por paciente. Un segundo intento no publica otro evento ni agrega auditoría. `EN_CONSULTA` y `ALTA` nunca escalan. | Ejecutar revisiones repetidas y concurrentes y competir con un cambio de estado. Verificar el resultado persistido y el número de acciones de negocio. |
| RN-04, p. 4 | Auditar registro, entrada a consulta, escalamiento y alta. Cada entrada contiene timestamp, ID del paciente, estado anterior, estado nuevo y tipo de evento. No existe endpoint para borrar auditoría. | Verificar los campos de cada acción, incluido el escalamiento que modifica el flag, y revisar las rutas expuestas. |
| RN-05, pp. 4, 6 | Toda respuesta clínica incluye al menos una fuente válida del corpus y se sustenta en sus secciones. Una fuente inexistente invalida la respuesta. Si no hay coincidencia relevante, emitir solo el aviso de que no existe protocolo disponible. | Validar ID y sección contra el corpus y verificar que respaldan el contenido. Probar una coincidencia ausente, una fuente inexistente y contenido que la fuente citada no sustenta. |

### Validaciones de entrada (p. 5)

| Campo | Rango o condición |
| --- | --- |
| Frecuencia cardíaca | 20–250 bpm |
| Presión sistólica | 60–260 mmHg |
| Presión diastólica | 30–160 mmHg y estrictamente menor que la sistólica |
| SpO₂ | 70–100 % |
| Temperatura | 34.0–42.0 °C |
| Dolor | 0–10 |
| GCS | 3–15 |
| Edad | 0–120 años |
| Nombre completo | 3–100 caracteres |
| Queja principal | Texto. La tabla no fija longitud. |

### Casos y corpus de referencia (pp. 5–6)

| Caso | FC | Sistólica | Diastólica | SpO₂ | Temp. °C | Dolor | GCS | Queja principal | Resultado |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| E1 | 130 | 180 | 110 | 97 | 36.8 | 8 | 15 | Dolor torácico | `CRITICO` |
| E2 | 95 | 150 | 95 | 91 | 37.0 | 4 | 15 | Dificultad para respirar | `URGENTE` |
| E3 | 88 | 130 | 85 | 98 | 38.2 | 6 | 15 | Fiebre | `URGENTE_2` |
| E4 | 72 | 120 | 80 | 99 | 36.5 | 2 | 15 | Herida por cortar | `NO_URGENTE` |
| E5 | 70 | 115 | 75 | 99 | 36.4 | 0 | 15 | Renovación de recetario | `NO_URGENTE_2` |
| E6 | 35 | 80 | 50 | 85 | 35.9 | 0 | 6 | Inconsciente | `CRITICO` |

La tabla original no incluye nombre ni edad. Las pruebas HTTP requerirán esos campos como datos sintéticos de prueba.

| Protocolo obligatorio | Secciones que se deben incorporar desde el PDF |
| --- | --- |
| `PROTO-001` Crisis Hipertensiva, manejo inicial | Definición, Medidas iniciales, Contraindicaciones |
| `PROTO-002` Sepsis, identificación temprana (qSOFA) | Criterios, Acciones iniciales |
| `PROTO-003` Deshidratación pediátrica | Clasificación, Rehidratación |

La implementación debe incorporar el texto de las siete secciones tal como figura en la p. 6 y conservar el ID y la sección para verificar las citas. La ampliación del corpus es opcional. Las tres consultas de referencia se deben usar en pruebas:

1. «¿Cuáles son las medidas iniciales ante una crisis hipertensiva?» debe responder con contenido de `PROTO-001` y citarlo.
2. «¿Cuándo se administra el primer antibiótico en sepsis?» debe responder con contenido de `PROTO-002` y citarlo.
3. «¿Cuál es el tratamiento de primera línea para la diabetes tipo 2?» debe responder con el aviso de que no existe protocolo disponible, sin contenido clínico.

## Tecnología y requisitos técnicos (pp. 1, 6–8)

| Área | Exigencia del enunciado | Implementación actual |
| --- | --- | --- |
| Servicios | Mínimo dos microservicios Java reactivos, Triage y Asistente Clínico. Diseño interno libre. Descomposición adicional justificada. | Un repositorio con dos aplicaciones desplegables de forma independiente. Java 21 y Maven 3.9 para compilar fuera de contenedores. |
| Stack y almacenamiento | Spring Boot 3, Spring WebFlux, Project Reactor `Mono`/`Flux` y PostgreSQL mediante R2DBC. Evitar bloqueo en el event loop. | Triage persiste paciente, auditoría y eventos pendientes en PostgreSQL. Redis persistente conserva la proyección de Asistente. Revisar el acceso al LLM y al almacén vectorial para mantener el event loop libre de trabajo bloqueante. |
| Kafka | Topic `triaje.eventos` con `paciente_registrado`, `paciente_escalado`, `paciente_en_consulta`, `paciente_alta`. Documentar formato. Se evalúan integración reactiva y backpressure. | Mensajes JSON versionados, clave por paciente, ID único de evento, versión del paciente, fecha, tipo, nivel, estado y flag necesarios para proyectar. Propagar correlación. Definir límites de concurrencia y confirmar el consumo después de persistir. |
| Resiliencia | Circuit breaker Resilience4j alrededor de llamadas al proveedor LLM, con fallback `503` explícito. Triage nunca depende de la disponibilidad del Asistente. | Separar falta de coincidencia de fallo del proveedor. Probar proveedor lento o caído y comprobar que Triage sigue operando. |
| RAG | Spring AI o LangChain4j. Vector store a elección y justificado en ADR. Se permiten proveedor y API key a elección. | Spring AI y GPT seleccionan secciones de un índice en memoria. La aplicación devuelve el texto y la cita del corpus. El proveedor se puede simular en pruebas. |
| Observabilidad | Probes de health y readiness, logs estructurados con correlación y Micrometer con conteos por nivel, escalamientos y latencia del LLM. OpenTelemetry es bonus. | Actuator y Micrometer. Correlación desde HTTP a Kafka y consumidores. Verificar los tres tipos de métricas y evitar que los logs incluyan datos clínicos o secretos. |
| Seguridad | Autenticación en endpoints con JWT o API key, documentada. Validación de entradas. Ninguna credencial hardcodeada. API key del LLM por variable de entorno y fuera de Git. | API key entregada mediante configuración externa. Documentar cómo acceder a las APIs y cómo operan las probes de Kubernetes. |
| Pruebas | Pruebas unitarias y de integración. LLM mockeable. Cobertura mínima de E1–E6, transiciones válidas e inválidas, idempotencia, citas RAG y caso sin coincidencia ni alucinación. Testcontainers o equivalente para PostgreSQL y Kafka es recomendado. | Pruebas de Maven y de integración contra Docker Compose. El HTTP `503` se prueba con un proveedor simulado que falla. |
| Local | Docker Compose debe levantar en un comando PostgreSQL, Kafka o equivalente, Redis y los dos servicios. | `docker compose up -d --build --wait` después de suministrar la configuración documentada en el README. |
| Azure | Manifests `Deployment`, `Service` y probes. Destino AKS o Azure Container Apps. URL desplegada con las APIs accesibles y manifests o IaC utilizados. | Manifests para AKS verificados con `kubectl kustomize`. El despliegue real y la URL pública quedan pendientes. |
| Documentación | Mínimo dos ADR, incluido el que justifica el almacén vectorial, README con diagrama y decisiones justificadas. RF-06 se documenta en README o ADR. | README con diagrama y tres ADR sobre Kafka y consistencia, recuperación del corpus y alertas SSE. |

## Diseño implementado

```mermaid
flowchart LR
    Cliente["Cliente de las APIs"] --> Triage["Triage · WebFlux"]
    Cliente --> Asistente["Asistente Clínico · WebFlux"]
    Triage -->|"R2DBC"| Postgres["PostgreSQL · pacientes, auditoría y eventos pendientes"]
    Triage -->|"publica"| Kafka["Kafka · triaje.eventos"]
    Kafka -->|"proyecta"| Asistente
    Asistente --> Redis["Redis · estado de urgencias"]
    Asistente --> Corpus["Índice · protocolos del enunciado"]
    Asistente -->|"Resilience4j"| LLM["Proveedor LLM"]
    Triage -->|"SSE para RF-06"| Medicos["Cliente autenticado del equipo médico"]
```

- **Triage y proyección.** El cambio clínico y su auditoría, que actúa como outbox, se escriben en la misma transacción. Redis aplica el evento por versión y actualiza los conteos de forma atómica. [ADR 001](docs/adr/001-kafka-event-flow.md)
- **Reporte.** PostgreSQL selecciona la primera entrada a consulta con `ROW_NUMBER() OVER`, calcula los conteos con agregados filtrados y el p95 con `percentile_cont`. Los pacientes sin consulta cuentan como registros y no aportan espera. [README](README.md)
- **Alertas.** SSE autenticado permite al cliente suscrito retomar el historial con el cursor de su último evento. El comportamiento se prueba desde un cliente HTTP. [ADR 003](docs/adr/003-escalation-alerts.md)
- **RAG.** GPT selecciona secciones recuperadas. La aplicación construye la respuesta con los pasajes y las referencias del corpus suministrado. [ADR 002](docs/adr/002-rag.md)

## Preguntas y decisiones que el PDF deja abiertas

La p. 8 dice que el evaluador no responderá preguntas durante el desarrollo. Esta tabla registra las decisiones aplicadas donde el enunciado dejaba detalles abiertos.

| Pregunta | Decisión aplicada |
| --- | --- |
| ¿Cómo se aplica el orden entre niveles 4 y 5? | El nivel 5 especializa el caso residual, como muestran E4 y E5. Una queja administrativa conserva la gravedad si ya corresponde a los niveles 1–3. |
| ¿Qué normalización admite la queja administrativa? | Se recortan espacios exteriores y se comparan los cinco valores sin distinguir mayúsculas, conservando los acentos. |
| ¿La evaluación incluye el instante exacto de vencimiento? ¿Un cambio de configuración afecta pacientes existentes? | Se escala cuando el tiempo supera la fecha límite. El SLA queda fijado al registrar. |
| ¿Qué representa el tiempo en el estado y cómo se auditan registro y flag? | Se devuelve en segundos desde el último cambio de estado clínico. El registro tiene estado previo nulo. Cuando solo cambia el flag, se conserva el mismo estado clínico antes y después. |
| ¿Qué límites, zona y tratamiento de vacíos tiene RF-05? | Rango `[desde, hasta)` por registro, horas UTC y p95 continuo. La primera consulta puede ser posterior al rango. Las horas con registros pero sin consultas tienen espera `null`. |
| ¿Cómo se trata el contexto de las 12 salas? | Los endpoints ofrecen una vista general. El PDF no aporta catálogo de sedes ni campos o filtros por sede. |
| ¿Qué forma tienen los contratos HTTP donde el PDF prescribe solo parte de la respuesta? | El [README](README.md#apis-y-decisiones-de-contrato) documenta los nombres JSON y los códigos de respuesta. La proyección devuelve los cinco niveles, incluidos los que tienen conteo cero. |
| ¿Qué evidencia se considera suficientemente relevante para el RAG? | El índice considera temas y términos específicos del corpus. El selector puede abstenerse y la aplicación valida que su selección corresponda a secciones recuperadas. La respuesta sin evidencia contiene el aviso y una lista de fuentes vacía. [ADR 002](docs/adr/002-rag.md) |
| ¿Cómo se entrega y valida la alerta al equipo médico? | RF-06 delega el canal. Se eligió SSE autenticado que permite retomar desde el último evento. La prueba usa un cliente HTTP. [ADR 003](docs/adr/003-escalation-alerts.md) |

## Recursos y dependencias para completar la entrega

| Recurso | Situación verificada o pendiente |
| --- | --- |
| Código, configuración e infraestructura del proyecto | Los servicios, las pruebas, el README y los ADR están implementados. Los manifests de AKS están preparados. Falta desplegar en Azure. |
| Java, Git y herramientas locales | Se verificó la compilación con Java Temurin 21 y Maven 3.9. Los manifests se revisaron con `kubectl kustomize`. |
| Motor Docker | Docker Compose levantó PostgreSQL, Kafka, Redis y ambos servicios para las pruebas de integración. |
| Proveedor LLM | GPT-5.4 mini se verificó con la API de OpenAI. La credencial se configura en el entorno. El proveedor simulado permite reproducir las pruebas sin credenciales. |
| GitHub | El repositorio [dev-webflux-prueba](https://github.com/senior23enginer-coder/dev-webflux-prueba) es público. |
| Azure | Se requiere una suscripción o entorno autorizado, permisos acordes al despliegue y recursos habilitados para las imágenes, servicios y exposición de las APIs. No hay entorno de destino ni URL verificados. |
| Fechas y canal de entrega | El enunciado indica tres días. Quedan por identificar el inicio, el cierre y los datos de entrega que haya comunicado quien organizó la prueba. |

Preguntas pendientes para el cierre de la entrega:

1. ¿Qué suscripción o entorno de Azure está autorizado para el despliegue y quién puede habilitar los recursos y permisos necesarios?
2. ¿Desde cuándo corre el plazo de tres días y por qué canal debe entregarse la URL?

## Cierre de aceptación (pp. 7–8)

| Entregable del PDF | Verificación antes de entregar |
| --- | --- |
| 1. Repositorio GitHub con código completo | Confirmar URL y acceso del evaluador. Revisar que el repositorio contiene fuentes y configuración reproducible sin credenciales. El historial progresivo con versiones funcionando se valora en la evaluación. |
| 2. README.md | Probar desde un checkout limpio el comando indicado. Revisar prerrequisitos, diagrama, tecnologías, decisiones justificadas y acceso a las APIs. |
| 3. Tests automatizados | Ejecutar y guardar el resultado de pruebas unitarias y de integración para la cobertura mínima y los flujos restantes de la matriz. |
| 4. Azure y manifests o IaC utilizados | Verificar desde fuera del entorno que las APIs responden en la URL desplegada con la autenticación documentada. Confirmar `Deployment`, `Service` y probes, y entregar la configuración de infraestructura usada. |
| 5. Mínimo dos ADR | Verificar que incluyen la justificación del vector store y las demás decisiones elegidas. Confirmar que la decisión y los supuestos de RF-06 constan en README o ADR. |

La evaluación incluye además diseño de microservicios, manejo de errores, seguridad, comprensión reactiva y backpressure, calidad del SQL, anti-alucinación, observabilidad, cobertura y autonomía. El criterio de cierre es aportar la evidencia de cada fila funcional y técnica, y comprobar los cinco entregables.

### Última verificación local

| Alcance | Resultado |
| --- | --- |
| Maven | 31 pruebas aprobadas. Incluyen E1–E6, transiciones, citas y el HTTP `503` ante fallo simulado del proveedor. |
| Docker Compose | 4 pruebas de integración aprobadas con GPT real. Los casos cubren validación, estados, proyección Redis, reporte, escalamiento, alertas SSE y citas o abstención. |
| Reconstrucción de la vista | En un entorno temporal, el Asistente reconstruyó el conteo desde Kafka con Redis vacío, un grupo nuevo y Triage detenido. |
| Observabilidad y corpus | Se verificaron las sondas de Compose y las tres métricas requeridas. Las siete secciones del corpus corresponden a los tres protocolos del PDF. |
| Kubernetes y Azure | Kustomize generó los dos Deployments, los dos Services y sus sondas. El despliegue en Azure y la URL pública están pendientes. |
