# Fargate-Exercise (Que bonito hace el readme el gemini) 

Cuatro microservicios independientes en Python, Java, Go y JavaScript. En local se ejecutan con Docker Compose y SQLite; en AWS con ECR, ECS Fargate y DynamoDB. La variable `DB_ENGINE` (`sqlite` o `dynamodb`) selecciona la base de datos sin cambiar el código.

| API | Lenguaje | Funcionalidad | Puerto | SQLite (local) | DynamoDB (AWS) |
|---|---|---|---|---|---|
| Users API | Python, Flask | CRUD de usuarios | 8000 | `/data/users.db` | `users_table` (clave `id`) |
| Auth API | Java 21 | Registro, login y tokens | 8001 | `/data/auth.db` | `auth_table` (clave `username`) |
| Orders API | Go | CRUD de pedidos | 8002 | `/data/orders.db` | `orders_table` (clave `id`) |
| Products API | Node.js, Express | CRUD de productos | 8003 | `/data/products.db` | `products_table` (clave `id`) |

## Arquitectura

- Local: cada contenedor guarda su base SQLite en un volumen Docker propio.
- AWS: una imagen por servicio en ECR y un clúster ECS con cuatro servicios Fargate, cada uno con IP pública. Un grupo de seguridad abre los puertos 8000 a 8003.
- Cada servicio tiene un rol IAM de tarea que solo permite acceder a su tabla DynamoDB, así que no se usan claves de acceso en el código.
- El secreto de firma del Auth API (`JWT_SECRET`) se guarda en SSM Parameter Store.
- Los logs se envían a CloudWatch.

## Estructura

- `users-api/`, `auth-api/`, `orders-api/`, `products-api/`: código fuente, Dockerfile y dependencias de cada servicio.
- `docker-compose.yml`: entorno local.
- `aws/dynamodb/`: definición de las tablas.
- `aws/task-definitions/`: definiciones de tarea de ECS.
- `aws/iam/`: políticas IAM.

Los archivos de `aws/` usan los marcadores `${ACCOUNT_ID}`, `${REGION}`, `${PROJECT}` y `${TABLE_NAME}`, que se reemplazan antes de usarlos.

## Endpoints

Todas las respuestas son JSON y todas las APIs exponen `GET /health`.

- Users: `GET|POST /users`, `GET|PUT|DELETE /users/{id}`. Cuerpo: `{"name", "email"}`.
- Auth: `POST /register` y `POST /login` con `{"username", "password"}`. `GET /validate` con la cabecera `Authorization: Bearer <token>`. `GET /accounts`, `GET|DELETE /accounts/{username}`.
- Orders: `GET|POST /orders`, `GET|PUT|DELETE /orders/{id}`. Cuerpo: `{"user_id", "product_id", "quantity", "status"}`.
- Products: `GET|POST /products`, `GET|PUT|DELETE /products/{id}`. Cuerpo: `{"name", "price", "stock"}`.

## Variables de entorno

| Variable | Local | AWS |
|---|---|---|
| `DB_ENGINE` | `sqlite` | `dynamodb` |
| `SQLITE_PATH` | `/data/<servicio>.db` | no se usa |
| `TABLE_NAME` | no se usa | `<servicio>_table` |
| `AWS_REGION` | no se usa | región del despliegue |
| `JWT_SECRET` | `local-dev-secret` | SSM Parameter Store |

## Ejecución local

```
docker compose up -d --build
curl http://localhost:8000/health
```

Los datos se mantienen después de `docker compose down` y `docker compose up -d`. Para borrarlos, usa `docker compose down -v`.

## Despliegue en AWS

Requisitos: AWS CLI v2 con sesión iniciada y Docker. Los comandos usan las variables `REGION`, `ACCOUNT` y `REGISTRY=<ACCOUNT>.dkr.ecr.<REGION>.amazonaws.com`.

1. Crear una tabla DynamoDB por servicio:
   `aws dynamodb create-table --cli-input-json file://aws/dynamodb/users_table.json` (repetir con las otras tres).
2. Crear un repositorio ECR por servicio y subir las imágenes:
   ```
   aws ecr create-repository --repository-name users-api
   aws ecr get-login-password | docker login --username AWS --password-stdin $REGISTRY
   docker build --platform linux/amd64 -t $REGISTRY/users-api:latest ./users-api
   docker push $REGISTRY/users-api:latest
   ```
3. Crear los roles IAM:
   - Un rol de ejecución `fargate-exercise-ecs-execution-role` con `aws/iam/ecs-tasks-trust-policy.json`, la política administrada `AmazonECSTaskExecutionRolePolicy` y `aws/iam/execution-role-ssm-policy.json`.
   - Por cada servicio, un rol `fargate-exercise-<servicio>-task-role` con `aws/iam/task-role-dynamodb-policy.json` apuntando a su tabla.
4. Guardar el secreto del Auth API:
   `aws ssm put-parameter --name /fargate-exercise/auth-api/jwt-secret --type SecureString --value <valor>`
5. Crear el clúster y la red:
   - `aws ecs create-cluster --cluster-name fargate-exercise-cluster`
   - Un grupo de seguridad que abra los puertos 8000 a 8003.
   - Un grupo de logs `/ecs/fargate-exercise/<servicio>` por servicio.
6. Registrar las definiciones de tarea de `aws/task-definitions/` y crear un servicio por API:
   ```
   aws ecs register-task-definition --cli-input-json file://users-api.json
   aws ecs create-service --cluster fargate-exercise-cluster --service-name users-api --task-definition users-api --desired-count 1 --launch-type FARGATE --network-configuration "awsvpcConfiguration={subnets=[<subnet>],securityGroups=[<sg>],assignPublicIp=ENABLED}"
   ```

En Windows PowerShell 5.1 el login de Docker en ECR debe ejecutarse con `cmd /c "..."`, porque el pipe de PowerShell altera el token.

## Validación

- `aws ecs describe-services` muestra los cuatro servicios con `launchType` FARGATE y una tarea en ejecución.
- La IP pública de cada tarea se obtiene de su interfaz de red. `http://<ip>:<puerto>/health` debe responder `"db_engine": "dynamodb"`.
- `aws dynamodb scan --table-name users_table` muestra los datos guardados.
- `aws ecs update-service --force-new-deployment` reemplaza las tareas; los datos siguen disponibles.
- `aws iam simulate-principal-policy` sobre el rol de un servicio contra la tabla de otro devuelve `implicitDeny`.
- `aws logs tail /ecs/fargate-exercise/<servicio>` muestra los logs.

## Limpieza

Al terminar, elimina los servicios, el clúster, los repositorios ECR, las tablas, los roles IAM, el parámetro SSM, los grupos de logs y el grupo de seguridad.
