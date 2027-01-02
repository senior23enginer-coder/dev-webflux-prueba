# Base Kubernetes para AKS

Esta base incluye un namespace, los dos Deployments, sus Services internos y sondas de arranque, vida y disponibilidad. La aplicación local utiliza Docker Compose. El destino AKS requiere un clúster autorizado, un registro de imágenes, PostgreSQL, Kafka y Redis accesibles desde el clúster.

## Configuración que debe proporcionar el entorno

| Objeto en `vidacruz` | Claves |
| --- | --- |
| ConfigMap `triage-config` | `TRIAGE_DB_URL`, `POSTGRES_USER`, `KAFKA_BOOTSTRAP_SERVERS` |
| Secret `triage-secret` | `POSTGRES_PASSWORD`, `APP_API_KEY` y autenticación de Kafka si aplica |
| ConfigMap `assistant-config` | `REDIS_HOST`, `REDIS_PORT`, `KAFKA_BOOTSTRAP_SERVERS`, `OPENAI_MODEL` |
| Secret `assistant-secret` | `APP_API_KEY`, `OPENAI_API_KEY` y autenticación de Redis o Kafka si aplica |

Construir las dos imágenes con el argumento `SERVICE`, publicarlas con etiquetas inmutables en el registro elegido y sustituir `vidacruz-triage:local` y `vidacruz-assistant:local` mediante un overlay Kustomize. Configurar el acceso del clúster al registro. Los parámetros de red, autenticación y TLS dependen de los servicios provisionados. Si Kafka se administra por separado, provisionar `triaje.eventos` con tres particiones y la replicación y permisos del entorno. Los secretos se suministran fuera de Git.

Publicar los prefijos `/triage` y `/asistente` mediante la entrada HTTPS del clúster. Comprobar que admite el flujo SSE. Verificar la URL externa y ambas APIs con una clave autorizada antes de entregar. El [README principal](../../README.md#demostración-en-azure) enlaza el entorno de demostración.

Para revisar la salida sin acceder a un clúster:

```sh
kubectl kustomize deploy/aks
```

## Despliegue con GitHub Actions

El workflow [Deploy to Azure Kubernetes Service](../../.github/workflows/deploy-aks.yml) se ejecuta manualmente desde `main` y usa el entorno `azure` de GitHub. Ejecuta `mvn verify` y la integración con Compose antes de publicar las dos imágenes en ACR. Aplica las imágenes a AKS por digest y comprueba el rollout de ambos servicios.

Antes de ejecutarlo, provisiona ACR y AKS con autenticación Microsoft Entra ID, y configura la entrada HTTPS, las dependencias y las credenciales de la aplicación. Un administrador del clúster debe crear primero el namespace `vidacruz` y los ConfigMaps y Secrets de la tabla anterior. El clúster debe tener acceso de lectura al registro.

Configura en el entorno `azure` las variables `AZURE_CLIENT_ID`, `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID`, `ACR_NAME`, `ACR_LOGIN_SERVER`, `AKS_RESOURCE_GROUP` y `AKS_CLUSTER_NAME`. En Microsoft Entra, crea una credencial federada con emisor `https://token.actions.githubusercontent.com`, audiencia `api://AzureADTokenExchange` y el sujeto exacto que GitHub emite para ese entorno. Este repositorio usa el [formato inmutable de GitHub](https://docs.github.com/en/actions/reference/security/oidc#immutable-subject-claims) `repo:<propietario>@<id-propietario>/<repositorio>@<id-repositorio>:environment:azure`. Limita los despliegues del entorno a `main`.

La identidad del workflow necesita acceso de escritura a las imágenes de ACR, permiso de lectura del recurso AKS para consultar la versión del clúster y el rol Azure Kubernetes Service Cluster User Role para obtener el contexto. En el API de Kubernetes necesita leer y aplicar los Deployments y Services en `vidacruz`. Usa permisos limitados al registro, clúster y namespace correspondientes. Los secretos de la aplicación se gestionan en el clúster.

## Infraestructura de la demostración

`demo/` contiene PostgreSQL 16, Kafka 3.9.1 y Redis 7.4 con almacenamiento persistente. Los tres se ejecutan con una réplica y se alcanzan desde los servicios internos del namespace. El gateway termina TLS, enruta los dos prefijos sin reescribir las rutas y permite el flujo SSE. Esta topología está dimensionada para la demostración de la prueba.

1. Aplica `namespace.yaml` y configura `triage-secret` y `assistant-secret` con la misma `APP_API_KEY`. Usa una contraseña exclusiva para PostgreSQL. En modo GPT real, añade `OPENAI_API_KEY` al Secret del Asistente. Para el modo de prueba, configura `APP_LLM_MODO=simulado` y `SPRING_AI_MODEL_CHAT=none`.
2. Crea el ConfigMap `gateway-public-host` con `PUBLIC_HOST` igual al nombre DNS público previsto, por ejemplo `<etiqueta>.<region>.cloudapp.azure.com`. Aplica `kubectl apply -f deploy/aks/demo` y anota el Service `gateway` con `service.beta.kubernetes.io/azure-dns-label-name=<etiqueta>`. La IP pública de AKS debe resolver ese nombre para que el gateway pueda obtener el certificado.
3. Ejecuta el workflow o aplica un overlay con las imágenes de ACR por digest. Verifica los rollouts en `vidacruz`, el certificado en la URL externa y las rutas autenticadas de Triage y Asistente con datos sintéticos.
