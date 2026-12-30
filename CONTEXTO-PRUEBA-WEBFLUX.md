# Contexto de implementación de la prueba Dev. WebFlux

Fuente única de requisitos: `enunciado-prueba-dev-webflux.pdf`, 8 páginas. Las referencias de página corresponden al orden del PDF. El documento está fechado el 29 de octubre de 2026, indica nivel Senior / Arquitecto y concede tres días. El inicio del plazo no figura en el PDF.

El correo formal confirma que se eval?an arquitectura de microservicios, programaci?n reactiva sin bloqueos en el event loop, integraci?n as?ncrona y resiliencia. Reitera Java con Spring Boot 3, WebFlux, Project Reactor, Kafka y R2DBC, as? como GitHub, README, pruebas unitarias y de integraci?n, Azure con manifests Kubernetes y al menos dos ADR.

## Alcance y estado

VidaCruz opera 12 salas de urgencias. El ejercicio busca uniformar la clasificación que hoy se hace manualmente, conservar el historial de atención y permitir que el personal médico consulte protocolos internos con respuestas sustentadas en sus fuentes. El alcance es backend, con APIs y eventos. El enunciado no pide frontend ni incorpora un identificador de sede al contrato.

La revisión inicial de `ceiba` encontró un directorio vacío, sin repositorio Git. Los requisitos de software se pueden abordar con el material suministrado, incluidos los ejemplos de triaje y el corpus mínimo. La implementación, las pruebas y la publicación están pendientes. Esta revisión cubre el enunciado completo. El cumplimiento de la solución se acredita ejecutando las verificaciones de este documento y completando los entregables externos.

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

| Área | Exigencia del enunciado | Decisión de implementación propuesta, pendiente de validar |
| --- | --- | --- |
| Servicios | Mínimo dos microservicios Java reactivos, Triage y Asistente Clínico. Diseño interno libre. Descomposición adicional justificada. | Un repositorio con dos aplicaciones desplegables de forma independiente. Java 21 disponible localmente y Maven Wrapper como herramienta de compilación. Fijar y probar el conjunto de versiones antes de implementar. |
| Stack y almacenamiento | Spring Boot 3, Spring WebFlux, Project Reactor `Mono`/`Flux` y PostgreSQL mediante R2DBC. Evitar bloqueo en el event loop. | Triage persiste paciente, auditoría y eventos pendientes en PostgreSQL. Redis persistente conserva la proyección de Asistente. Revisar el acceso al LLM y al almacén vectorial para mantener el event loop libre de trabajo bloqueante. |
| Kafka | Topic `triaje.eventos` con `paciente_registrado`, `paciente_escalado`, `paciente_en_consulta`, `paciente_alta`. Documentar formato. Se evalúan integración reactiva y backpressure. | Mensajes JSON versionados, clave por paciente, ID único de evento, versión del paciente, fecha, tipo, nivel, estado y flag necesarios para proyectar. Propagar correlación. Definir límites de concurrencia y confirmar el consumo después de persistir. |
| Resiliencia | Circuit breaker Resilience4j alrededor de llamadas al proveedor LLM, con fallback `503` explícito. Triage nunca depende de la disponibilidad del Asistente. | Separar falta de coincidencia de fallo del proveedor. Probar proveedor lento o caído y comprobar que Triage sigue operando. |
| RAG | Spring AI o LangChain4j. Vector store a elección y justificado en ADR. Se permiten proveedor y API key a elección. | Evaluar Spring AI con índice en memoria de las siete secciones. Mantener metadatos de origen. El modelo propone pasajes y la aplicación comprueba que cada pasaje devuelto existe en la sección recuperada antes de construir la respuesta. Evaluar relevancia con las consultas de referencia y aislar el proveedor para pruebas. |
| Observabilidad | Probes de health y readiness, logs estructurados con correlación y Micrometer con conteos por nivel, escalamientos y latencia del LLM. OpenTelemetry es bonus. | Actuator y Micrometer. Correlación desde HTTP a Kafka y consumidores. Verificar los tres tipos de métricas y evitar que los logs incluyan datos clínicos o secretos. |
| Seguridad | Autenticación en endpoints con JWT o API key, documentada. Validación de entradas. Ninguna credencial hardcodeada. API key del LLM por variable de entorno y fuera de Git. | API key entregada mediante configuración externa. Documentar cómo acceder a las APIs y cómo operan las probes de Kubernetes. |
| Pruebas | Pruebas unitarias y de integración. LLM mockeable. Cobertura mínima de E1–E6, transiciones válidas e inválidas, idempotencia, citas RAG y caso sin coincidencia ni alucinación. Testcontainers o equivalente para PostgreSQL y Kafka es recomendado. | Añadir integración para reporte SQL, proyección Redis, alerta, autenticación y modo degradado, con infraestructura local reproducible. |
| Local | Docker Compose debe levantar en un comando PostgreSQL, Kafka o equivalente, Redis y los dos servicios. | Usar Kafka y `docker compose up --build` tras suministrar la configuración externa documentada. Verificar arranque desde un checkout limpio con los prerrequisitos instalados. |
| Azure | Manifests `Deployment`, `Service` y probes. Destino AKS o Azure Container Apps. URL desplegada con las APIs accesibles y manifests o IaC utilizados. | AKS como propuesta de destino para probar los mismos manifests Kubernetes. El entorno, el registro de imágenes y los servicios de datos dependen de los recursos que se habiliten. |
| Documentación | Mínimo dos ADR, incluido el que justifica el almacén vectorial, README con diagrama y decisiones justificadas. RF-06 se documenta en README o ADR. | Documentar integración y consistencia de eventos, selección del almacén vectorial y canal de alertas. |

## Diseño propuesto y puntos por comprobar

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
    Triage -->|"SSE propuesto para RF-06"| Medicos["Cliente autenticado del equipo médico"]
```

- **Triage y consistencia.** Se propone persistir el cambio clínico, la auditoría y el evento pendiente en una misma transacción (patrón outbox). El escalamiento debe revalidar de forma atómica estado, flag y vencimiento al escribir. El publicador reutilizaría el mismo ID ante reintentos de transporte. La proyección debe tolerar redelivery y respetar la versión del paciente. La aceptación distingue un segundo intento de escalar, que no crea otro evento ni auditoría, de la reentrega de un evento ya existente. Probar el reinicio del publicador y del consumidor.
- **Proyección.** Conservar estado y versión por paciente. Aplicar en una operación indivisible el cambio que actualiza la proyección y los conteos si se materializan. Para reconstruir tras perder Redis, definir y probar cómo se vuelven a consumir los eventos retenidos y qué retención se requiere. Verificar que consulta y alta directa tienen el efecto correcto.
- **Reporte.** Propuesta de SQL: agrupar por hora del registro, seleccionar la primera entrada a consulta con `ROW_NUMBER() OVER` o equivalente, y calcular los conteos por nivel con agregados filtrados y el p95 con `percentile_cont`. Los pacientes sin entrada a consulta cuentan como registros y tienen espera desconocida. La selección de cohorte, la ventana temporal y la representación de valores vacíos deben quedar documentadas y cubiertas por pruebas.
- **Alertas.** Propuesta para RF-06: flujo autenticado de Server-Sent Events (SSE) que un cliente del equipo médico pueda consumir, con ID de alerta estable y capacidad de recuperar alertas tras reconexión dentro de la ventana de retención que se defina. El mensaje llevaría ID del evento, ID de paciente, nivel y hora de escalamiento. Se puede demostrar desde un cliente HTTP sin frontend ni proveedor externo de mensajería. La premisa que debe quedar en el ADR es que el equipo dispone de un cliente suscrito. Quedan por verificar recuperación tras desconexión, acceso y ausencia de alertas duplicadas.
- **RAG.** La cita por sí sola puede ser válida y no respaldar una afirmación. La propuesta limita el contenido clínico devuelto a pasajes comprobables del corpus y usa recuperación por sección. Se debe probar relevancia, cita y fidelidad por separado, además del aviso sin coincidencia y el `503`. El texto fuente proviene del enunciado.

## Preguntas y decisiones que el PDF deja abiertas

La p. 8 dice que el evaluador no responderá preguntas durante el desarrollo. Conviene registrar las siguientes cuestiones como decisiones explícitas del proyecto. Las interpretaciones indicadas aquí son propuestas para revisar, salvo las respaldadas directamente por un ejemplo.

| Pregunta | Evidencia o decisión necesaria |
| --- | --- |
| ¿Cómo se aplica el orden entre niveles 4 y 5? | Aplicar la especialización administrativa al caso residual, avalada por E4 y E5. Verificar que una queja administrativa no modifica los niveles 1–3. |
| ¿Qué normalización admite la queja administrativa? | E5 demuestra la necesidad de aceptar diferencias de mayúsculas. Queda por fijar si se recortan espacios y si se aceptan diferencias de acentos o variantes. El PDF enumera cinco valores y no define sinónimos. |
| ¿La evaluación incluye el instante exacto de vencimiento? ¿Un cambio de configuración afecta pacientes existentes? | El texto usa «superó» y también define un tiempo máximo. Probar el caso exacto y documentar la comparación elegida. Definir si el SLA se fija al registrar o si se recalcula con la configuración vigente. |
| ¿Qué representa el tiempo en el estado y cómo se auditan registro y flag? | Definir campo y unidad del tiempo. Propuesta: medir a partir del último cambio de estado clínico y conservar la marca por separado. Definir cómo representar el estado previo del registro y ambos estados al cambiar solo el flag. |
| ¿Qué límites, zona y tratamiento de vacíos tiene RF-05? | Propuesta para documentar: rango semiabierto `[desde, hasta)` por fecha de registro, agrupación UTC, primera consulta aunque sea posterior al rango y esperas calculadas solo sobre pacientes con consulta. Definir horas vacías, `null` cuando no hay esperas, precisión y p95 continuo antes de fijar el contrato de salida. |
| ¿Cómo se trata el contexto de las 12 salas? | El PDF no aporta catálogo de sedes ni campos o filtros por sede. La lectura directa de los endpoints es una vista general. Documentarlo antes de introducir segmentación o modificar contratos. |
| ¿Qué forma tienen los contratos HTTP donde el PDF prescribe solo parte de la respuesta? | Fijar nombres JSON definitivos, tipos, granularidad de los campos, reglas para nulos o texto vacío, códigos de éxito, respuesta para ID inexistente y esquema de errores. Preservar `400`, `409` y `503` en los casos que sí los exigen. Definir cómo se representan los niveles sin pacientes. |
| ¿Qué evidencia se considera suficientemente relevante para el RAG? | Definir selección y umbral con datos de prueba, comprobación de citas y conducta frente a una salida inválida del LLM. La ausencia de evidencia debe devolver solo el aviso. Documentar el envoltorio JSON y la lista de fuentes vacía para ese caso. |
| ¿Cómo se entrega y valida la alerta al equipo médico? | RF-06 delega la decisión. Definir canal, destino o suscripción, acceso, contenido, reintentos, recuperación y demostración. SSE es la propuesta de este análisis. |

## Recursos y dependencias para completar la entrega

| Recurso | Situación verificada o pendiente |
| --- | --- |
| Código, configuración e infraestructura del proyecto | El directorio estaba vacío antes de la revisión. Se necesita crear los dos servicios, sus pruebas, la documentación y el despliegue. |
| Java, Git y herramientas locales | Java Temurin 21.0.11, Git y los clientes Docker y Compose responden. Maven, Gradle, Azure CLI y GitHub CLI no se encontraron en `PATH`. Se encontró `kubectl`. El uso de un wrapper es una decisión de implementación. |
| Motor Docker | `docker info` no se conectó al motor Linux de Docker Desktop. Se necesita un motor disponible para verificar Compose y las integraciones que lo usen. |
| Proveedor LLM | El proveedor y el modelo quedan a elección. Para verificar la integración real se requiere un proveedor habilitado y su credencial en el entorno. El mock permite comprobar la lógica de aplicación y simular fallos. |
| GitHub | Se requiere una cuenta u organización con permisos para alojar el repositorio. Si es privado, se necesita la identidad del evaluador para habilitar acceso. |
| Azure | Se requiere una suscripción o entorno autorizado, permisos acordes al despliegue y recursos habilitados para las imágenes, servicios y exposición de las APIs. No hay entorno de destino ni URL verificados. |
| Fechas y canal de entrega | El enunciado indica tres días. Quedan por identificar el inicio, el cierre y los datos de entrega que haya comunicado quien organizó la prueba. |

Preguntas para el titular del proyecto, pendientes solo cuando se pase a implementación o entrega:

1. ¿Qué suscripción o entorno de Azure está autorizado para el despliegue y quién puede habilitar los recursos y permisos necesarios?
2. ¿En qué cuenta u organización de GitHub se hará la entrega y se prefiere repositorio público o privado? Si es privado, ¿qué usuario del evaluador requiere acceso?
3. ¿Hay un proveedor LLM ya habilitado para la prueba o se deja la selección al candidato? La credencial se configura por variable de entorno.
4. ¿Desde cuándo corre el plazo de tres días y por qué canal debe entregarse la URL?

## Cierre de aceptación (pp. 7–8)

| Entregable del PDF | Verificación antes de entregar |
| --- | --- |
| 1. Repositorio GitHub con código completo | Confirmar URL y acceso del evaluador. Revisar que el repositorio contiene fuentes y configuración reproducible sin credenciales. El historial progresivo con versiones funcionando se valora en la evaluación. |
| 2. README.md | Probar desde un checkout limpio el comando indicado. Revisar prerrequisitos, diagrama, tecnologías, decisiones justificadas y acceso a las APIs. |
| 3. Tests automatizados | Ejecutar y guardar el resultado de pruebas unitarias y de integración para la cobertura mínima y los flujos restantes de la matriz. |
| 4. Azure y manifests o IaC utilizados | Verificar desde fuera del entorno que las APIs responden en la URL desplegada con la autenticación documentada. Confirmar `Deployment`, `Service` y probes, y entregar la configuración de infraestructura usada. |
| 5. Mínimo dos ADR | Verificar que incluyen la justificación del vector store y las demás decisiones elegidas. Confirmar que la decisión y los supuestos de RF-06 constan en README o ADR. |

La evaluación incluye además diseño de microservicios, manejo de errores, seguridad, comprensión reactiva y backpressure, calidad del SQL, anti-alucinación, observabilidad, cobertura y autonomía. El criterio de cierre es aportar la evidencia de cada fila funcional y técnica, y comprobar los cinco entregables.
