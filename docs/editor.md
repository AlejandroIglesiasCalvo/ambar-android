# Crear y compartir widgets en Ámbar 3.0.0

Puedes crear un diseño en el móvil, importar una plantilla JSON o enviar un cambio visual por ADB. Para las dos primeras opciones basta con [instalar Ámbar](../README.md#primeros-pasos).

## Probar Mi día

1. Descarga [mi-dia.json](mi-dia.json) en el teléfono. Si el navegador abre el archivo como texto, guarda el contenido JSON sin el resto de la página.
2. Abre **Ámbar → Mis widgets → Importar** y elige el archivo en el selector de Android. Revisa la vista previa y pulsa **Importar**. El diseño aparece en **Guardados**.
3. Pulsa **Editar**. La base muestra fecha, tiempo, dos citas, consumo y Dot. En formato amplio se añade la previsión junto a las citas. Si no usas Home Assistant, toca **Consumo de hoy → Quitar bloque** en cada formato que lo contenga.
4. Pulsa **Guardar → Añadir al inicio** y confirma la colocación si Android lo pide. El tamaño inicial sugerido es 4 × 2. El lanzador determina el espacio disponible.

Para conservar la posición de un widget, abre el menú del diseño y elige **Aplicar a un widget**. Comprueba el número y el tamaño de la copia antes de pulsar **Aplicar**. En el bloqueo, cualquier persona que mire la pantalla puede ver el contenido del diseño.

## Ajustar el tamaño y recuperar un diseño

**Auto** define el diseño general. Al editar **Compacto** o **Amplio** creas una variante independiente. Ámbar usa **Compacto** por debajo de 380 dp de ancho y **Amplio** a partir de 380 dp. Si falta la variante correspondiente, usa **Auto**. El ancho lo comunica Android en píxeles independientes de la densidad (dp). Dos widgets del mismo ancho pueden compartir formato aunque estén en pantallas distintas.

- Para recuperar la adaptación automática de una variante, selecciónala y pulsa **Volver a Auto → Restablecer**.
- Para editar una sola copia, abre **Mis widgets → En pantalla → Editar diseño**. Los widgets clásicos parten de una plantilla de bloques. Revisa el resultado antes de aplicarlo.
- Para ocultar los títulos de las citas o las baterías de accesorios, abre **En pantalla → ⋮ → Visibilidad**. Estos ajustes se guardan por widget y se mantienen al restaurar el diseño. Los sensores que añadas siguen siendo visibles.
- Para recuperar el estado anterior, abre el menú de esa copia y elige **Deshacer último cambio**. Se conserva un paso. Para retirar el diseño de bloques, elige **Restaurar diseño original**. Cada operación avanza la revisión de esa copia.
- Para conservar una versión independiente antes de experimentar, elige **Guardar una copia**. Los diseños guardados y los widgets colocados se editan por separado. La biblioteca admite hasta 64 diseños.

Si aparece **Amplía el widget**, aumenta su altura o quita bloques. Cuando combines **Calendario** y **Próximas citas** en **Mis widgets** o **Calendario**, reserva espacio para seleccionar el día y desplazar su lista. Sin el mes, **Próximas citas** muestra las entradas que caben hasta el límite elegido.

## Sensores y controles

Primero [vincula Home Assistant](../README.md#home-assistant). El selector consulta los nombres e identificadores de los tipos de entidad compatibles. Si el servidor no ofrece esa lista, escribe el identificador de una entidad que conozcas. Elige cada vínculo en el teléfono.

| Bloque | Configuración |
| --- | --- |
| Sensor | Muestra el estado de una entidad de tipo `sensor`, `binary_sensor`, `counter`, `input_number`, `number` o `input_boolean`. |
| Indicador | Elige un valor numérico y fija un mínimo y un máximo. |
| Gráfica · 24 h | Elige un valor numérico con historial disponible en Home Assistant. La gráfica agrupa las lecturas en intervalos de 30 minutos y deja huecos cuando faltan datos. |
| Botón de casa | Pulsa **Configurar acción**, elige una entidad y revisa la operación, el nombre visible y **Pedir confirmación**. |
| Abrir Casa | Abre el panel configurado en Companion o en el navegador. |

El indicador y la gráfica admiten `sensor`, `counter`, `input_number` y `number`. Solo la gráfica necesita consultar el historial. Ámbar comparte las consultas por sensor entre los diseños colocados y conserva las lecturas cifradas. Si ves **Sin actualizar**, comprueba la conexión antes de interpretar el valor.

Los botones admiten encender y apagar luces, interruptores y climatización, ajustar una temperatura en °C, controlar un aspirador, activar una escena o ejecutar una automatización o un script. La disponibilidad depende del equipo y de tu cuenta. Una escena, automatización o script puede afectar a varios dispositivos.

**Pedir confirmación** se activa de forma predeterminada. Si lo desactivas, tocar ese botón con el móvil desbloqueado puede enviar la orden inmediatamente. Si ves **Amplía el botón**, dale más espacio para que se lean la acción y su destino. Si aparece **Resultado sin confirmar**, comprueba el estado en Home Assistant antes de repetir la orden. Ámbar no reintenta automáticamente las órdenes.

Cerrar la sesión de Ámbar elimina los vínculos a sensores y acciones de los diseños, incluidas las copias para deshacer. Vuelve a elegirlos al vincular otra cuenta.

## Formato de las plantillas

Para compartir un diseño, abre su menú en **Guardados → Exportar plantilla**. La exportación sustituye el nombre por **Diseño compartido** y omite los textos libres, las claves locales, los sensores y las acciones vinculadas. Conserva los tipos de bloque, la distribución, los estilos y los límites de los indicadores. Revisa esos valores antes de compartir el archivo.

También puedes escribir una plantilla JSON. Este ejemplo crea dos bloques sin vínculos. Tras importarlo, elige el sensor y configura el botón en el teléfono.

~~~json
{
  "version": 1,
  "name": "Sensor y control",
  "base": {
    "blocks": [
      { "part": "GAUGE", "span": 2, "min": 0, "max": 100 },
      { "part": "ACTION", "span": 2 }
    ]
  }
}
~~~

Guarda el archivo en UTF-8 con un máximo de 65 536 bytes. Usa JSON estricto, con claves únicas y sin comentarios. El [lector de plantillas](../app/src/main/java/dev/ambar/widgets/studio/DesignCodec.kt) rechaza campos desconocidos.

| Campo | Valor admitido |
| --- | --- |
| `version` | Entero `1`, obligatorio. |
| `name` | Nombre opcional de 1 a 64 caracteres. No puede contener solo espacios. |
| `base` | Formato obligatorio con su propia lista `blocks`. |
| `compact` y `wide` | Formatos opcionales completos. Cada uno incluye su propia lista `blocks`. |

En cada formato, `blocks` contiene de 1 a 12 bloques. Puedes añadir `accent` en formato `#RRGGBB`, `opacity` como entero de 0 a 100, `scale` de 0.85 a 1.15 y `columns` como entero `0` (automático), `1` o `2`. En espacios muy estrechos Ámbar usa una sola columna.

Cada bloque necesita `part`. Usa uno de estos valores en mayúsculas.

| Grupo | Valores |
| --- | --- |
| Fecha, hora y previsión | `DATE`, `CLOCK`, `WEATHER`, `FORECAST` |
| Calendario y accesorios | `AGENDA`, `MONTH`, `ACCESSORIES` |
| Casa | `POWER`, `ENERGY`, `SENSOR`, `GRAPH`, `GAUGE`, `ACTION` |
| Accesos y texto | `DOT`, `HOME`, `REFRESH`, `SETTINGS`, `TEXT` |

Los demás campos del bloque son opcionales.

| Campo | Función |
| --- | --- |
| `span` | `1` para una celda o `2` para la fila completa. |
| `weight` | Altura relativa de `1` a `3`. |
| `count` | De `1` a `6` citas o accesorios visibles, según el espacio. |
| `min` y `max` | Límites numéricos del indicador entre −1 000 000 000 y 1 000 000 000. El mínimo debe ser menor que el máximo. |
| `text` | Texto de una línea de hasta 160 caracteres para `TEXT`. Omítelo en los demás bloques. |

Una plantilla puede incluir un bloque `ACTION` vacío. Se rechazan campos como `binding`, `entity`, `service`, `key`, `id` y `revision`. La importación manual siempre muestra una vista previa. Guardarla en la biblioteca deja los widgets colocados como estaban.

## Entrega opcional por ADB

Usa esta vía solo con un ordenador de confianza que ya tenga autorización para [Android Debug Bridge](https://developer.android.com/tools/adb). Ámbar comprueba la identidad de la consola de Android y su permiso `DUMP`. Cualquier ordenador autorizado para esa consola puede enviar diseños compatibles. **La entrega directa se guarda sin pedir confirmación en el teléfono.** Si usas un asistente, revisa y aprueba el contenido y el destino antes del envío.

Los ejemplos usan Bash, `adb` y `uuidgen` desde la raíz del proyecto. Elige el dispositivo correcto y define `ANDROID_SERIAL` en tu terminal. Usa una misma terminal para cada envío y su comprobación. Cada entrega necesita un identificador nuevo de 16 a 64 letras ASCII, números, guiones o guiones bajos. Envía un solo archivo cada vez.

### Añadir una plantilla a la biblioteca

El siguiente envío incorpora el ejemplo en **Guardados**. Mantiene intactos los widgets colocados.

~~~sh
proveedor='content://dev.ambar.widgets.studio'
envio=$(uuidgen)
adb -s "$ANDROID_SERIAL" shell content write --uri "$proveedor/v1/library/$envio" < docs/mi-dia.json
adb -s "$ANDROID_SERIAL" shell content call --uri "$proveedor" --method receipt --arg "$envio"
~~~

Espera a ver `result=APPLIED` y `revision=1`. Vuelve a abrir **Mis widgets → Guardados** y comprueba que aparece **Mi día · dos citas**. Si recibes otro resultado, consulta [cómo interpretar el recibo](#comprobar-el-recibo).

### Modificar el aspecto de una sola copia

1. Busca el número de la copia en **Mis widgets → En pantalla**. Usa solo los dígitos de **N.º** y consulta su revisión actual.

   ~~~sh
   proveedor='content://dev.ambar.widgets.studio'
   read -r -p 'Introduce el número del widget > ' widget
   adb -s "$ANDROID_SERIAL" shell content call --uri "$proveedor" --method revision --arg "$widget"
   ~~~

2. Revisa el cambio y el destino. El ejemplo ajusta la opacidad del formato base al 80 %. Si ese tamaño usa una variante independiente, el cambio de la base se verá solo en los tamaños que sigan **Auto**. Introduce el entero devuelto en `revision`, que puede ser cero.

   ~~~sh
   read -r -p 'Introduce la revisión comprobada > ' revision
   envio=$(uuidgen)
   printf '%s' '{"base":{"opacity":80}}' | adb -s "$ANDROID_SERIAL" shell content write --uri "$proveedor/v1/widget/$widget/$revision/$envio"
   ~~~

3. Comprueba el recibo y vuelve a consultar la revisión de esa copia.

   ~~~sh
   adb -s "$ANDROID_SERIAL" shell content call --uri "$proveedor" --method receipt --arg "$envio"
   adb -s "$ANDROID_SERIAL" shell content call --uri "$proveedor" --method revision --arg "$widget"
   ~~~

Con `APPLIED`, la revisión del recibo debe ser la anterior más uno. Si la revisión actual es mayor, alguien ha vuelto a modificar esa copia. Comprueba el resultado en pantalla antes de decidir si necesitas otro cambio.

El envío a una copia acepta un cambio visual parcial. Omite `version`, `name` y `blocks`. La revisión protege los cambios hechos desde que se consultó la copia.

| Destino | Cambios permitidos |
| --- | --- |
| Widget clásico con su diseño original | Solo `base` con `accent`, `opacity` o `scale`. La opacidad mínima es 55 en inicio y 0 en los widgets de bloqueo. |
| Diseño de bloques | En los formatos ya existentes, `base`, `compact` o `wide`, puedes cambiar `accent`, `opacity` y `scale`. |
| Formato de bloques sin `ACTION` | También admite `columns` y `order`. El orden debe incluir una sola vez cada índice de la lista actual, comenzando por 0. |

Para añadir bloques, cambiar textos o elegir acciones, usa el editor. La entrega visual respeta los vínculos locales. Puedes deshacerla en el menú de la copia.

### Comprobar el recibo

El envío y la validación son asíncronos. La salida de `content write` por sí sola no acredita que el diseño se haya guardado. Para consultar el mismo envío, conserva el valor de `envio` y repite únicamente la consulta.

~~~sh
adb -s "$ANDROID_SERIAL" shell content call --uri "$proveedor" --method receipt --arg "$envio"
~~~

| Resultado | Qué hacer |
| --- | --- |
| `PENDING` | Espera unos segundos y consulta el mismo recibo. |
| `APPLIED` | Comprueba la revisión devuelta y abre la biblioteca o el widget correspondiente. |
| `REJECTED` | Revisa el formato, la capacidad de la biblioteca y, para un cambio visual, la revisión del destino. Corrige el problema antes de generar otro identificador. |
| `UNKNOWN` | Comprueba primero la biblioteca o la revisión actual del widget. El resultado es incierto. Evita reenviar a ciegas. |

Ámbar conserva los últimos 64 recibos de entregas aceptadas. Si el sistema rechaza el acceso por ADB, utiliza **Mis widgets → Importar** para las plantillas completas o edita el aspecto desde el teléfono.
