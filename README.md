# Tabi Restaurante

Prototipo de operacion para restaurantes con backend Java y frontend React.

## Ejecutar

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\run.ps1
```

Luego abrir:

```text
http://localhost:8080
```

## Usuarios de prueba

La contrasena de todos es `1234`.

- `gerente`: crea categorias, productos, precios e ingredientes con medidas.
- `mesero`: inicia pedidos indoor o take away y los envia a cocina.
- `cocinero`: recibe pedidos en tiempo real, navega platos tipo swipe y finaliza pedidos.

## Flujo de prueba

1. Ingresar como `gerente` y crear una categoria, por ejemplo `Pastas`.
2. Agregar un producto con precio e ingredientes medidos, por ejemplo `Carbonara`.
3. Salir e ingresar como `mesero`.
4. Crear un pedido indoor o take away. Los IDs diarios quedan como `InDoor 1`, `Take Away 2 Marcelo`, `InDoor 3`.
5. Salir e ingresar como `cocinero` para ver los pedidos pendientes.

## Notas tecnicas

- El backend usa `HttpServer` del JDK y mantiene datos en memoria para este prototipo.
- Cocina recibe actualizaciones por Server-Sent Events, evitando polling.
- El frontend usa React servido como archivos estaticos. Para evitar `npm`, React se carga por CDN en `frontend/index.html`.
