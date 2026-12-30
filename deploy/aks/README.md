# Base Kubernetes para AKS

Esta base incluye un namespace, los dos Deployments, sus Services internos y sondas de arranque, vida y disponibilidad. La aplicación local utiliza Docker Compose. El destino AKS requiere un clúster autorizado, un registro de imágenes, PostgreSQL, Kafka y Redis accesibles desde el clúster.

## Configuración que debe proporcionar el entorno

| Objeto en `vidacruz` | Claves |
| --- | --- |
| ConfigMap `triage-config` | `TRIAGE_DB_URL`, `POSTGRES_USER`, `KAFKA_BOOTSTRAP_SERVERS` |
| Secret `triage-secret` | `POSTGRES_PASSWORD`, `APP_API_KEY` y autenticación de Kafka si aplica |
| ConfigMap `asistente-config` | `REDIS_HOST`, `REDIS_PORT`, `KAFKA_BOOTSTRAP_SERVERS`, `OPENAI_MODEL` |
| Secret `asistente-secret` | `APP_API_KEY`, `OPENAI_API_KEY` y autenticación de Redis o Kafka si aplica |

Construir las dos imágenes con el argumento `SERVICIO`, publicarlas con etiquetas inmutables en el registro elegido y sustituir `vidacruz-triage:local` y `vidacruz-asistente:local` mediante un overlay Kustomize. Configurar el acceso del clúster al registro. Los parámetros de red, autenticación y TLS dependen de los servicios provisionados. Si Kafka se administra por separado, provisionar `triaje.eventos` con tres particiones y la replicación y permisos del entorno. Los secretos se suministran fuera de Git.

Publicar los prefijos `/triage` y `/asistente` mediante la entrada HTTPS del clúster. Comprobar que admite el flujo SSE. Verificar la URL externa y ambas APIs con una clave autorizada antes de entregar. Esta base no acredita una URL desplegada.

Para revisar la salida sin acceder a un clúster:

```sh
kubectl kustomize deploy/aks
```
