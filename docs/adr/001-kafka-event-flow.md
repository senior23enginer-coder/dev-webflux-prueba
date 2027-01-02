# ADR 001 · Separar Triage y Asistente mediante Kafka

**Estado** · Implementado.

Triage es la fuente de verdad de los registros y la auditoría en PostgreSQL. Mantiene el flujo clínico cuando el Asistente o el proveedor GPT están indisponibles. Una fila de auditoría también actúa como outbox hasta que Kafka confirma la publicación. Esto evita perder el evento si falla el envío después de confirmar el cambio clínico.

Dentro de cada servicio, los casos de uso dependen de puertos propios. Triage decide clasificación y transiciones en su núcleo. El adaptador de PostgreSQL controla los bloqueos, ejecuta la transacción de escalamiento y resuelve el reporte con SQL. Las tareas programadas invocan los casos de uso y el emisor Kafka se ocupa del envío. En Asistente, el consumidor convierte el mensaje en una actualización de la proyección. El adaptador Redis aplica el cambio de versión y conteos de forma atómica.

El topic `triaje.eventos` lleva JSON con campo `esquema` en versión 1. Usa el UUID del paciente como clave. El valor contiene `eventoId`, `pacienteId`, `version`, `timestamp`, `tipo`, `nivel`, `estado`, `escalado` y `correlacion`. Los tipos son `paciente_registrado`, `paciente_en_consulta`, `paciente_escalado` y `paciente_alta`. Así la proyección puede interpretar cada evento sin consultar la API de Triage.

PostgreSQL serializa actualizaciones del paciente. La publicación ordena los cambios por versión de paciente. Puede repetirse la entrega del mismo evento si el proceso se detiene después de la confirmación de Kafka y antes del commit en PostgreSQL. Redis aplica cada versión una vez y actualiza los conteos en la misma operación. La vista es eventualmente consistente.

El entorno local usa un broker, un volumen por servicio y retención Kafka indefinida para permitir reconstruir. Si se pierde Redis, el Asistente debe releer el tópico desde el principio con una proyección vacía y un grupo de consumo nuevo. Docker Compose permite configurar ese grupo por medio de `ASISTENTE_KAFKA_GRUPO`. Tras verificar la reconstrucción, se conserva el grupo nuevo al reiniciar el Asistente. Para otro entorno deben definirse replicación, retención y capacidad.
