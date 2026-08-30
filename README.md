# Tabi Restaurante

Tabi centraliza la operacion entre gerente, meseros y cocina. El backend usa Spring Boot, PostgreSQL, Flyway y sesiones persistidas en base de datos; React y sus dependencias se sirven desde la misma aplicacion para que las tablets no dependan de una conexion externa.

## Flujo operativo

- El gerente administra categorias, productos, recetas y disponibilidad. Un producto agotado sigue visible pero no puede agregarse a pedidos nuevos.
- El mesero crea pedidos indoor con mesa o take away con nombre de retiro. Puede registrar observaciones generales y por plato.
- Un pedido se puede editar o cancelar mientras todos sus platos esten pendientes. Cuando cocina inicia uno, el pedido queda bloqueado.
- Cocina mueve cada plato de `PENDING` a `IN_PROGRESS` y luego a `COMPLETED`. El pedido se completa automaticamente cuando todos sus platos estan listos.
- Los cambios de menu, pedidos y estados se distribuyen en tiempo real a las sesiones del restaurante.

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

Las pruebas cubren login, hash de contrasena, sesiones persistidas, CSRF, autorizacion por rol, receta historica, productos agotados y las transiciones de estado de pedidos y platos.
