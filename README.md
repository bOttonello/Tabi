# Tabi Restaurante

Tabi centraliza la operacion entre gerente, meseros y cocina. El backend usa Spring Boot, PostgreSQL, Flyway y sesiones persistidas en base de datos; el frontend React se sirve desde la misma aplicacion.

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

- `gerente`: administra categorias y productos.
- `mesero`: crea pedidos.
- `cocinero`: finaliza pedidos.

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

Las pruebas cubren login, hash de contrasena, sesiones persistidas, CSRF, autorizacion por rol y persistencia de pedidos con su receta historica.
