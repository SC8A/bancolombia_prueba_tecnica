# envios-api — demostración de integración con el CRM

Servicio pequeño con Spring Boot 4.1, Java 21, WebFlux, PostgreSQL y un simulador HTTP.
Registra cada cambio antes de publicarlo al CRM. El registro local y el evento
pendiente se confirman en una sola transacción (transactional outbox).

## Ejecutar

Requiere JDK 21 o posterior y, para el arranque manual, PostgreSQL.
Se incluye Maven Wrapper para descargar Maven 3.9.16 en el primer uso.
Con Docker Compose se puede iniciar una base local de demostración:

```sh
docker compose up -d postgres
```

También se puede usar una instalación existente de PostgreSQL con una base vacía.
La aplicación inicializa sus tablas y admite las variables `DB_URL`, `DB_USER`,
`DB_PASSWORD`, `CRM_URL` y `CRM_TIMEOUT_MS`. Los valores predeterminados corresponden
al entorno local del archivo Compose. Las credenciales de ejemplo son exclusivamente locales.

Para conectar una base propia, copiar `.env.example` a `.env` en la raíz del
proyecto y ajustar `DB_URL`, `DB_USER` y `DB_PASSWORD`. Spring Boot importa este
archivo al arrancar desde la raíz. Usar formato Java Properties (sin comillas
alrededor de los valores). El archivo `.env` está excluido de Git.

**Importante:** En la ruta src\main\resources\schema.sql copie y pegue este schema en la base de datos que va a conectar para que este proyecto funcione.


En otra terminal, iniciar el CRM simulado (puerto 8081):

```sh
java src/main/java/com/cordela/envios/CrmSimulator.java
```

En otra terminal, iniciar el backend (puerto 8080):

```powershell
.\mvnw.cmd spring-boot:run
```

En Linux o macOS, utilizar `./mvnw spring-boot:run`.

## Probar la API

Ejemplo en PowerShell. El identificador es el del cambio, no el de la guía.
Debe conservarse al repetir la misma solicitud.

```powershell
$id = [guid]::NewGuid().ToString()
$body = @{ id = $id; state = 'EN_CAMINO' } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri http://localhost:8080/envios/normal-42/cambios -ContentType application/json -Body $body
Invoke-RestMethod -Method Post -Uri http://localhost:8080/envios/normal-42/cambios -ContentType application/json -Body $body
Invoke-RestMethod -Uri "http://localhost:8080/cambios/$id"
Invoke-RestMethod -Uri http://localhost:8081/stats/normal-42
```

El POST devuelve 202 después del commit local. Al consultar más tarde debe
aparecer `CONFIRMED`. Repetir el POST con el mismo ID y datos recupera el mismo
evento. Usar el mismo ID con datos diferentes devuelve 409. Los contadores del
simulador aumentan una sola vez por evento confirmado. Para repetir una
demostración usar una guía nueva, pues los contadores se agregan por guía.

El simulador selecciona el comportamiento por prefijo de la guía:

| Guía | Comportamiento del CRM | Resultado esperado |
|---|---|---|
| `normal-42` | Aplica y confirma. | `CONFIRMED` |
| `reintento-42` | Primera llamada rechazada temporalmente antes de aplicar. | `CONFIRMED`, dos intentos |
| `rechazo-42` | Rechazo definitivo. | `REJECTED` |
| `agotado-42` | Rechazo temporal en todos los intentos. | `EXHAUSTED`, tres intentos |
| `incierto-42` | Aplica y demora su respuesta cinco segundos. | `UNCERTAIN` con timeout predeterminado de dos segundos |

La cabecera `X-CRM-Outcome` de la simulación declara `APPLIED` o `NOT_APPLIED`.
Es un contrato ficticio para probar la política de errores. El CRM del enunciado
requiere validar si existe una confirmación equivalente. Un error de transporte,
un timeout o una respuesta sin confirmación suficiente produce `UNCERTAIN`.

## Pruebas

```powershell
.\mvnw.cmd test
```

En Linux o macOS, utilizar `./mvnw test`.

Las pruebas unitarias ejercitan la clasificación y el límite de reintentos.
La integración levanta Spring Boot en un puerto aleatorio, PostgreSQL real
embebido (Zonky) y el simulador HTTP en otro puerto. No requiere Docker. Verifica
duplicados concurrentes, conflicto de contenido, reintento seguro, rechazo,
agotamiento, orden durante un reintento y pausa de una guía cuando se pierde
la respuesta.

## Decisiones y alcance

- PostgreSQL conserva el estado operativo y cada evento. La versión se asigna
  en orden de registro bajo un bloqueo de fila por guía. Se supone que los
  cambios recibidos ya representan transiciones autorizadas por el origen.
- El controlador y el despachador ejecutan JDBC en un scheduler acotado. La
  llamada HTTP con WebClient permanece reactiva. El pool admite cuatro hilos,
  alineado con las cuatro conexiones del datasource.
- Se permite una sola instancia del servicio en esta demostración. Un intento
  interrumpido se conserva como incierto al reiniciar. Un evento posterior
  espera mientras exista un anterior de la misma guía sin confirmar. Rechazos
  definitivos, intentos agotados y resultados inciertos requieren revisión
  operativa antes de continuar esa guía. Resolverlos por conciliación está fuera
  de la interfaz mínima de la demo.
- La demo usa un evento por llamada y un despacho en curso. En temporada alta
  se proyectan 216.000 cambios diarios frente a 100.000 llamadas. Con cuatro
  eventos efectivos por lote serían 54.000 llamadas iniciales. En producción
  se agruparían hasta 200 cambios de distintas guías con espera máxima acordada
  y límites de concurrencia y cuota compartidos entre réplicas. También se
  comprobarían los resultados parciales según el contrato real del CRM.
- La deduplicación local evita insertar y despachar dos veces el mismo ID al
  ingresar. PostgreSQL no puede confirmar por sí solo el efecto de un intento
  remoto cuyo resultado se perdió. La pausa y conciliación evitan un reenvío
  ciego sin prometer exactamente una aplicación en el CRM.
