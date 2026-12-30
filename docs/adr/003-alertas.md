# ADR 003 · Entregar escalamiento al equipo médico mediante SSE

**Estado** · Implementado.

La API de Triage expone un flujo SSE para el cliente autenticado del equipo médico. Cada alerta proviene del registro de auditoría del escalamiento y contiene el ID del evento, ID del paciente, prioridad y fecha. La misma clave de API protege el flujo durante la prueba.

Se eligió SSE porque el equipo recibe el evento en una conexión activa y puede reconectar con el cursor `Last-Event-ID`, sin introducir un proveedor de mensajería ni un frontend. El cliente debe permanecer suscrito o reconectar con su último cursor para recibir el historial. En el entorno de prueba, la auditoría conserva el historial sin vencimiento y el cliente puede deduplicarlo por ID de evento.

La tarea de SLA adquiere un bloqueo transaccional para ordenar los lotes de alertas y actualizar el flag una sola vez, incluso si hay varias réplicas. La consulta SSE obtiene lotes acotados y respeta el cursor. En Azure se debe verificar que la exposición HTTP mantenga el streaming y permita reconectar.
