# Tabi Restaurante

Tabi centraliza la operacion entre gerente, meseros y cocina. El backend usa Spring Boot, PostgreSQL, Flyway y sesiones persistidas en base de datos; React y sus dependencias se sirven desde la misma aplicacion para que las tablets no dependan de una conexion externa.

## Flujo operativo

- El gerente administra categorias, productos, recetas y disponibilidad. Un producto agotado sigue visible pero no puede agregarse a pedidos nuevos.
- El mesero crea pedidos indoor con mesa o take away con nombre de retiro. Puede registrar observaciones generales y por plato.
- Un pedido se puede editar o cancelar mientras todos sus platos esten pendientes. Cuando cocina inicia uno, el pedido queda bloqueado.
- Cocina mueve cada plato de `PENDING` a `IN_PROGRESS` y luego a `COMPLETED`. Cuando todos estan listos, el pedido pasa a `READY` y avisa al mesero.
- El mesero confirma la entrega desde "Listos para retirar". Solo entonces el pedido pasa a `COMPLETED`; se registran usuario y hora de confirmacion. Los pedidos listos siguen visibles aunque cambie el dia.
- Mesero y cocina pueden marcar pedidos pendientes o en preparacion como urgentes. Cocina ordena primero los urgentes y luego por antiguedad, sin interrumpir el plato seleccionado.
- Cocina muestra tiempo total del pedido, espera del plato y preparacion en minutos y segundos. Los tiempos se calculan con marcas persistidas y la hora del servidor.
- El gerente dispone de un tablero de metricas del servicio junto a la administracion del menu.
- Los cambios de menu, pedidos y estados se distribuyen en tiempo real a las sesiones del restaurante.

## Avisos y confirmacion

El aviso "listo" es visual y permanece en la lista de retiro hasta la confirmacion. El boton "Activar sonido" habilita ademas el aviso sonoro en cada tablet; el navegador requiere esta interaccion antes de reproducir audio. Cocina tambien ve los pedidos pendientes de retiro.

La conexion en vivo se recupera automaticamente y vuelve a consultar el estado al reconectarse o recuperar el foco. Una consulta cada 30 segundos recupera cambios perdidos y actualiza el dia de servicio. Los botones de envio y avance se bloquean durante la solicitud; el servidor bloquea el pedido para impedir confirmaciones duplicadas y transiciones incompatibles.

## Metricas del servicio

El tablero del gerente y `GET /api/metrics` muestran:

- Cantidad y estados de los pedidos creados en la fecha local del restaurante, incluidas cancelaciones.
- Entregas confirmadas de esos pedidos y cierres historicos sin confirmacion registrada.
- Pedidos activos y listos para retirar de cualquier fecha, para visibilizar pendientes anteriores.
- Promedios de espera para iniciar, preparacion, creacion hasta listo, retiro y tiempo total hasta entrega. Cada promedio informa su cantidad de muestras; sin muestras muestra "Sin datos".

Los tiempos son por pedido: preparacion va desde el primer plato iniciado hasta el ultimo listo. Se excluyen cancelados e intervalos ausentes o negativos. Una entrega de un pedido del dia anterior sigue perteneciendo a su fecha de creacion.

La migracion `V3__kitchen_delivery.sql` conserva los pedidos historicos cerrados sin inventar una entrega. `completed_at` y `completed_by` siguen registrando la finalizacion de cocina; `delivered_at` y `delivered_by` registran la confirmacion del mesero. La prioridad tiene usuario y fecha de ultima modificacion.

## Ejecutar para desarrollo

El perfil `dev` usa una base H2 persistente en `out/dev`, por lo que el menu y los pedidos sobreviven los reinicios sin requerir instalaciones adicionales.

```powershell
.\run.cmd
```

Abrir `http://localhost:8080`.

El script de PowerShell sigue disponible como alternativa:

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\run.ps1
```

## Ejecutar con PostgreSQL

La configuracion principal espera PostgreSQL en `localhost:5432` con base, usuario y contrasena `tabi`. Si Docker esta disponible:

```powershell
docker compose up -d postgres
powershell -ExecutionPolicy Bypass -File .\scripts\run-postgres.ps1
```

La conexion puede configurarse con estas variables:

```text
DB_URL=jdbc:postgresql://localhost:5432/tabi
DB_USER=tabi
DB_PASSWORD=tabi
SECURE_COOKIE=false
TABI_BOOTSTRAP_PASSWORD=1234
```

En produccion se deben usar secretos propios, HTTPS y `SECURE_COOKIE=true`.

## Usuarios iniciales

Los usuarios se crean una sola vez al iniciar una base nueva. Sus contrasenas se almacenan con BCrypt.

- `gerente`: administra categorias, productos y disponibilidad.
- `mesero`: crea, edita y cancela pedidos segun su estado.
- `cocinero`: inicia y finaliza cada plato.

La contrasena inicial es `1234` y se puede cambiar con `TABI_BOOTSTRAP_PASSWORD` antes del primer inicio.

## Seguridad

- La sesion se guarda en la base y se entrega mediante una cookie `HttpOnly`.
- El servidor valida el rol en cada endpoint; ocultar controles en React no concede permisos.
- Las escrituras requieren token CSRF.
- Los datos de menu, pedidos y eventos quedan asociados al restaurante y al usuario responsable.

## Verificacion

```powershell
mvn test
```

Las pruebas cubren login, hash de contrasena, sesiones persistidas, CSRF, autorizacion por rol, receta historica, productos agotados, prioridades, preparacion parcial, confirmacion de entrega, pedidos del dia anterior, aislamiento por restaurante y calculo de metricas. Tambien verifican la migracion desde V2 y dos tablets finalizando platos o confirmando entregas simultaneamente.

Para revisar la sintaxis del frontend:

```powershell
node --check frontend/app.js
```

Validacion de esta actualizacion: 17 pruebas automatizadas aprobadas sobre H2 y sintaxis JavaScript verificada. Queda pendiente la revision visual y sonora en tablets, porque el navegador integrado no estuvo disponible, y ejecutar la suite contra PostgreSQL real.
