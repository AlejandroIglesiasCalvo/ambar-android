# Ámbar

**Ámbar 3.1.0** incluye ocho widgets y un editor para Android 12 o posterior. En **Mis widgets** puedes combinar la previsión, tus citas, sensores y accesos directos. El diseño se adapta al ancho disponible. Puedes editar cada copia del escritorio o del bloqueo sin quitarla de su sitio.

**Descarga gratis la APK firmada desde la sección Releases de este repositorio.** La app se entrega sin ubicación predefinida, cuentas, servidores ni entidades. Puedes usar el reloj, el calendario y Tiempo sin configurar Home Assistant.

Para probar el editor, descarga la [plantilla Mi día](docs/mi-dia.json) y elígela en **Mis widgets → Importar**. La [guía del editor](docs/editor.md) explica cómo adaptarla, compartir un diseño y entregarlo por ADB.

| Widget | Qué puedes hacer |
| --- | --- |
| Calendario | Toca un día para consultar su agenda. Pulsa **Hoy** o el nombre del mes para volver a la fecha actual en ese widget. Una banda une los eventos de varios días. La vista amplia añade un acceso a Dot. |
| Hoy | Consulta la semana y las próximas citas. |
| Tiempo | Toca la temperatura para consultar las próximas 24 horas y los próximos siete días. El indicador actualiza la previsión y el acceso a Dot abre ChatGPT. |
| Casa | Consulta los sensores que elijas. La vista amplia incluye potencia, energía, baterías e incidencias cuando hay datos disponibles. |
| Reloj y Dot | Consulta la hora y la fecha, abre las alarmas o accede a ChatGPT. |
| Mis widgets | Crea una composición desde cero o elige una de la biblioteca. Puedes ajustar el formato compacto y el amplio por separado. |
| Bloqueo · Reloj | Muestra la hora, la fecha y el tiempo local sobre tu fondo. Puedes ocultar la hora o cambiar el contraste. |
| Bloqueo · Agenda | Muestra las citas en curso y las que quedan hoy. Añade automáticamente la batería de los accesorios conectados que comparten su nivel. |

![Vista interactiva de la pantalla de bloqueo en un teléfono plegable](docs/bloqueo/preview.png)

**Prueba el diseño con tu foto.** Descarga `Ambar-Bloqueo.html` desde Releases y ábrelo en el navegador. La [demo interactiva](docs/bloqueo/index.html) permite alternar entre el teléfono plegado y desplegado, elegir una foto o un cartel y simular citas y accesorios. Funciona sin conexión. La foto que elijas se queda en la memoria de la página y se descarta al cerrarla. La demo usa datos ficticios y no cambia tu móvil.

## Primeros pasos

1. Descarga el archivo con extensión `.apk` de la última versión. Si quieres verificarlo, descarga también `SHA256SUMS` y ejecuta `sha256sum --ignore-missing -c SHA256SUMS` en la carpeta de descarga.
2. Instala y abre Ámbar. Añade un widget desde la app o desde el selector de widgets de Android.
3. Para mostrar tus citas, concede el permiso de lectura del calendario. Antes de colocar una agenda en el bloqueo, revisa qué títulos y detalles quedarán visibles.
4. Si necesitas datos de casa o un enlace a Dot, abre **Configurar conexiones**. Rellena solo los campos que vayas a utilizar y pulsa **Guardar**.

Las vistas previas usan lecturas y citas de ejemplo. Los widgets colocados muestran los datos de tu instalación.

## Mis widgets

1. Abre **Mis widgets → Crear desde cero** o elige **Plantillas → Usar plantilla**.
2. Pulsa **Añadir bloque**. Toca cada bloque para ajustar su ancho y su altura relativa. Arrástralo por el asa o usa las flechas para cambiar el orden.
3. En **Apariencia**, ajusta las columnas, el color, la opacidad y el tamaño del texto. Comprueba el resultado en **Compacto** y **Amplio**. Los cambios en uno de esos formatos lo independizan de **Auto**. Pulsa **Volver a Auto** para que vuelva a seguir el diseño general.
4. Pulsa **Guardar**. Desde **Guardados**, elige **Añadir al inicio** o abre el menú **Aplicar a un widget** para sustituir un diseño en su posición actual. Si tu lanzador no admite la primera opción, añade **Ámbar → Mis widgets** desde el selector de Android.

**En pantalla** identifica cada copia por su número y tamaño. Elige **Editar diseño** para cambiar solo esa copia. En su menú puedes **Guardar una copia**, **Deshacer último cambio** o **Restaurar diseño original** cuando corresponda. Editar o eliminar un diseño guardado deja intactas las copias que ya están en pantalla.

Los widgets originales conservan sus funciones hasta que les apliques un diseño de bloques. El editor parte de una plantilla equivalente. Si quieres conservar la agenda de bloqueo con sus botones de paginación, ajusta su estilo en **Tus widgets → Configurar**.

## Calendario y Solo punto

Para destacar un cumpleaños sin ocupar espacio en la agenda, abre **Calendario → Cumpleaños · Solo punto** y marca la entrada. Si falta en **Sugerencias**, prueba **Todo el día**. Se admiten eventos de un día completo. Comprueba si la elección afecta a una **Serie anual** o a **Solo esta fecha**.

La marca se comparte entre los widgets. Conserva un punto en la vista mensual con detalles y oculta la cita en los recuentos, la agenda, Hoy y el bloqueo. Los recordatorios del calendario siguen activos. Desmarca la entrada o pulsa **Volver a mostrar todos** para recuperarla.

## Pantalla de bloqueo

Los dos widgets se colocan por separado. Necesitas un editor de bloqueo que admita widgets de aplicaciones. En Samsung puedes usar Good Lock con LockStar. La disponibilidad de las opciones depende de la versión de One UI.

1. Elige el fondo en el editor de bloqueo. En **LockStar → Widgets de aplicaciones → Ámbar**, coloca **Bloqueo · Reloj** en una zona despejada de la foto y **Bloqueo · Agenda** por encima de los accesos inferiores. En un plegable repite el ajuste en cada pantalla.
2. En **Ámbar → Tus widgets → Configurar**, ajusta el color, la opacidad y el tamaño de letra. Activa **Texto oscuro** sobre fondos claros. Si mantienes el reloj de Samsung, desactiva **Mostrar la hora** en Ámbar para evitar duplicarlo. Si prefieres el reloj de Ámbar y ClockFace admite un diseño de texto vacío, puedes aplicar ese diseño al reloj del sistema.
3. La agenda conserva los eventos de día completo, los de varios días, las citas en curso y las próximas citas de hoy. Si no caben, desplaza la lista. Activa **Pasar citas con botones** si LockStar intercepta el gesto. Con más de 30 citas se usan páginas. La agenda se reduce al quedar menos citas.
4. **Cualquier persona que mire el bloqueo puede ver los títulos, lugares, zona del tiempo y nombres de accesorios.** Desactiva **Mostrar títulos de citas** para mostrar «Ocupado» y la hora. Desactiva **Mostrar detalles** para ocultar lugares y accesorios. Quita ambos widgets si prefieres mantener todos esos datos ocultos.

### Batería automática de accesorios

Para ver las baterías, abre **Ámbar → Batería de accesorios** y pulsa **Permitir dispositivos cercanos**. Basta con ese permiso. Al conectar un accesorio compatible, su nombre y su porcentaje aparecen en la agenda. Al desconectarlo, la fila se ajusta al resto de accesorios. Si no queda ninguna lectura válida, la agenda recupera todo el espacio. La batería del teléfono queda en la barra del sistema.

Ámbar consulta el servicio estándar de batería de Bluetooth LE solo en [conexiones ya activas](https://developer.android.com/reference/android/bluetooth/BluetoothManager#getConnectedDevices(int)). También aprovecha los [avisos de batería de Android](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/heads/main/android/app/src/com/android/bluetooth/btservice/RemoteDevices.java) cuando el sistema los entrega. En Android 17 comprueba las [conexiones clásicas y LE](https://developer.android.com/reference/android/bluetooth/BluetoothDevice#isConnected(int)) y usa una [lectura oportunista](https://developer.android.com/reference/android/bluetooth/BluetoothGattConnectionSettings.Builder#setOpportunisticEnabled(boolean)). En versiones anteriores comprueba la conexión mediante GATT. Algunos accesorios comunican la batería solo a su propia aplicación. En otros casos, el primer nivel llega cuando cambia la carga o al volver a conectar el accesorio.

También puedes añadir el bloque **Baterías** a un diseño. Solo se muestra con los detalles activos y lecturas disponibles. Ámbar escucha los cambios de conexión y aprovecha la tarea local del calendario cada 30 minutos. Android puede aplazarla. Descarta los valores que superan una hora en el siguiente redibujado. Las lecturas y los identificadores se mantienen en memoria. Para desactivar la función en toda la app, retira **Dispositivos cercanos** en los permisos de Android.

## Tiempo local

Toca la temperatura o la previsión en **Tiempo**, la cabecera de **Casa**, el reloj de bloqueo o los bloques **Tiempo** y **Previsión** del editor. También puedes tocar un aviso meteorológico o entrar en **Ámbar → Tiempo local → Ver previsión**.

Desliza la gráfica de **Por horas** para consultar cómo cambian la temperatura y la probabilidad de precipitación durante las próximas 24 horas. En **Próximos 7 días**, toca un día para ver su estado del cielo y las horas de salida y puesta del sol. La pantalla comparte la última previsión con los widgets.

<p align="center">
  <img src="docs/tiempo/compacta.png" width="32%" alt="Previsión en pantalla estrecha con gráfica de temperatura y siete días">
  <img src="docs/tiempo/amplia.png" width="61%" alt="Previsión en pantalla ancha con más horas visibles">
</p>

*Vistas de la edición pública en un emulador, con localidad y datos meteorológicos de ejemplo.*

La ubicación está desactivada de inicio. Para consultar el tiempo de tu zona, sigue estos pasos.

1. Abre **Ámbar → Tiempo local → Configurar Tiempo** o pulsa el engranaje de la previsión.
2. Lee el aviso y pulsa **Usar ubicación precisa** o **Usar ubicación aproximada**. Confirma la opción en Android. Para pasar de aproximada a precisa, vuelve a pulsar **Usar ubicación precisa**. Si Android omite el aviso, abre **Permisos → Ubicación** en los ajustes de la aplicación y activa la precisión.
3. Con **Mientras se usa la aplicación**, abre la previsión y pulsa **Actualizar previsión** o toca el punto del widget Tiempo. La búsqueda precisa puede tardar unos 20 segundos. También puedes pulsar **Actualizar ahora**.
4. Si quieres que se actualice con la app cerrada, pulsa **Abrir ajustes de Android → Permisos → Ubicación → Permitir siempre** y vuelve a Ámbar. Android [gestiona ese permiso por separado](https://developer.android.com/develop/sensors-and-location/location/permissions/background). La frecuencia y la precisión se eligen por separado.
5. Pulsa **Desactivar y borrar previsión** para cancelar las consultas y borrar el dato local. Para retirar permisos, usa los ajustes de Android.

**Datos enviados.** Ámbar envía por HTTPS a [Open-Meteo](https://open-meteo.com/en/docs) la latitud y la longitud redondeadas a 0,01° con ubicación precisa o a 0,1° con aproximada, junto con los parámetros de la previsión. El servicio ve tu IP y [puede guardar registros hasta 90 días](https://open-meteo.com/en/terms). La aplicación usa la API gratuita para uso no comercial, sin clave. Revisa esas condiciones antes de usarla en una aplicación comercial.

**Nombre de la zona.** El teléfono identifica el municipio con un índice local de límites de España. En otras zonas busca una población cercana. El resultado depende de la señal y puede variar cerca de un límite municipal. La consulta meteorológica recibe únicamente la posición redondeada. Ámbar cifra la última previsión con su zona y hora. No guarda las coordenadas del móvil, el historial de ubicaciones ni las URL de las consultas.

**Actualización y consumo.** Ámbar pide una lectura puntual a Android. En modo preciso puede recurrir al GPS si las otras fuentes no bastan. Detiene la búsqueda cuando obtiene una lectura útil o vence el plazo. Con permiso en segundo plano y un widget que use la previsión, WorkManager programa una sola actualización meteorológica cada 30 minutos. Android puede aplazarla por reposo o ahorro de batería. La app descarta posiciones de más de 10 minutos y lecturas con incertidumbre superior a 20 km. Si falta señal, permiso o red, indica el problema. No muestra la previsión de casa como sustituta. A los 45 minutos solicita retirar la previsión caducada. Si Android retrasa el redibujado, el escritorio puede conservar la imagen anterior hasta la siguiente actualización.

### Avisos del tiempo

En **Configurar Tiempo**, activa **Avisos del tiempo** y concede el permiso de notificaciones si Android lo solicita. Ámbar aprovecha la misma consulta meteorológica para avisarte de lluvia, tormentas, viento, posibles heladas y cambios de temperatura. Los avisos son opcionales y respetan los ajustes de sonido de Android.

Ámbar calcula los avisos a partir del pronóstico de Open-Meteo. Puede avisar con hasta una hora de antelación para lluvia, dos para lluvia fuerte y tres para tormentas o rachas de al menos 60 km/h. Un chubasco local puede pasar inadvertido. Para fenómenos peligrosos, consulta los avisos oficiales de tu zona, como los de [AEMET en España](https://www.aemet.es/es/eltiempo/prediccion/avisos).

Activa **Silenciar durante el descanso** para elegir un intervalo diario en la hora local del teléfono. Si activas **Resumen al terminar el descanso**, recibirás como máximo un resumen al día con la primera previsión reciente tras ese intervalo. Para recibir avisos con la app cerrada, mantén en pantalla un widget con previsión y permite la ubicación en segundo plano. Los avisos dependen del siguiente refresco disponible.

## Conexiones opcionales

### Home Assistant

Introduce el origen HTTPS de tu servidor, con puerto si lo necesitas. Omite las rutas, los parámetros y las credenciales. Para abrir una vista concreta, añade su ruta en **Ruta del panel**. Ámbar intenta abrir la aplicación Companion y, si no está disponible, utiliza el navegador.

Para vincular tu cuenta basta con la URL del servidor. Los campos de energía, dispositivos e incidencias son opcionales. Rellénalos para el panel clásico de Casa o para los bloques **Potencia** y **Consumo de hoy**.

Pulsa **Guardar** y después **Vincular**. Autoriza el acceso desde tu servidor en el navegador. Ámbar mantiene su propia sesión, independiente de Companion. Para cambiar el servidor, cierra la sesión de Ámbar antes de editar las conexiones.

En **Mis widgets**, añade **Sensor**, **Indicador** o **Gráfica · 24 h** y pulsa **Elegir sensor**. Busca por nombre o escribe el identificador de la entidad. La gráfica requiere un sensor numérico con historial. Los bloques de un mismo sensor comparten consultas. Ámbar programa el refresco de Casa cada 30 minutos cuando hay widgets con lecturas y una sesión vinculada. Android puede aplazarlo por ahorro de batería, reposo o falta de red.

Para enviar una orden, añade **Botón de casa → Configurar acción** y elige su destino. **Pedir confirmación** está activo inicialmente en cada botón. Si lo desactivas, un toque con el teléfono desbloqueado puede ejecutar la orden. **Abrir Casa** solo abre el panel. Consulta [qué acciones admite el editor y cómo comprobar el resultado](docs/editor.md#sensores-y-controles).

### Dot

El acceso directo requiere la app de ChatGPT. Puedes guardar un enlace HTTPS con la ruta `/dots`. Si lo dejas vacío o la app no reconoce el enlace, Ámbar intenta abrir ChatGPT. El inicio de voz depende de la versión y de las funciones disponibles en tu cuenta.

## Privacidad

- Los campos de conexión empiezan vacíos. Las conexiones, los diseños de la biblioteca, las marcas de Solo punto y las lecturas de sensores se guardan cifrados con claves de Android Keystore. La aplicación excluye esos datos de la copia de seguridad y de la transferencia entre dispositivos.
- **Exportar plantilla** conserva los bloques y su aspecto. Sustituye el nombre por uno genérico y omite los textos libres, las lecturas y los vínculos locales. Comprueba el archivo antes de compartirlo.
- Ámbar lee el calendario de Android con tu permiso. No modifica las citas ni las envía a Home Assistant. Ten en cuenta que el lanzador muestra el contenido de los widgets en el escritorio.
- La vinculación de Home Assistant usa OAuth con PKCE. Durante ese proceso se abre temporalmente un puerto local en `127.0.0.1` para recibir la respuesta del navegador.
- Para eliminar la configuración, cierra la sesión, pulsa **Configurar conexiones**, selecciona **Borrar campos** y guarda los cambios.
- [ambar.properties.example](ambar.properties.example) recoge los nombres de los campos sin valores. Gradle no lee este archivo, `ambar.local.properties` ni variables de conexión. Evita subir datos personales, capturas, tokens o claves de firma al repositorio.

## Desarrollo

El proyecto usa JDK 17, Gradle 9.5.0, Android SDK Platform 37 y Build Tools 37.0.0. Configura `ANDROID_HOME` o indica la ruta del SDK en `local.properties` con `sdk.dir`.

Desde la raíz del proyecto, ejecuta las pruebas y compila con Gradle.

~~~sh
gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
gradle :app:assembleRelease
~~~

La APK de depuración se genera en `app/build/outputs/apk/debug/`. La compilación de distribución genera una APK sin firmar en `app/build/outputs/apk/release/`. Para distribuir tu propia compilación, fírmala con una clave externa al repositorio. El identificador de aplicación es `dev.ambar.widgets`.

Para ejecutar las pruebas instrumentadas, usa un emulador limpio y ejecuta `gradle :app:connectedDebugAndroidTest`. La prueba del proveedor de calendario requiere una agenda ficticia y se omite de forma predeterminada.

La prueba `LockWidgetTest` comprueba cómo cambia la agenda en ambos tamaños con cero, uno y dos accesorios simulados. Para probar además los widgets con un anfitrión de Android, usa un emulador desechable y concede el permiso de vincular widgets de prueba. Ejecuta el caso `bothPiecesBindAndUseOnlyTheAndroidPermission` con `-e lockBind true` sin permiso Bluetooth. Repite con `-e lockBind true -e lockAuto true` tras conceder **Dispositivos cercanos**. La compatibilidad de cada accesorio físico depende de los niveles que comunique al sistema.

Ejecuta `WeatherRenderTest` exclusivamente en un emulador Android desechable x86_64 sin cuentas. Cada caso usa el argumento `mockWeather` con uno de estos valores.

- `denied` comprueba el rechazo sin permisos de ubicación.
- `enabled` requiere ubicación aproximada, permiso en segundo plano y la operación de simulación de ubicaciones habilitada para la app. Simula dos trayectos y prueba lecturas caducadas, falta de red y ausencia de posición.
- `schedule` requiere los permisos anteriores y la vinculación de widgets de prueba. Comprueba el intervalo de 30 minutos y la cancelación al desactivar Tiempo.
- `precise` requiere también ubicación precisa. Simula un GPS válido y dos proveedores poco fiables. Comprueba el municipio, el redondeo de la consulta y las dos superficies.

Para comprobar el acceso a la previsión desde los widgets, ejecuta `ForecastScreenTest` en ese emulador limpio con el permiso de ubicación aproximada concedido y Tiempo aún desactivado. Usa `-e mockWeather screen` y añade `-e night true` para la variante nocturna. Ejecuta `WeatherNoticesTest` con `-e testNotices denied` o `-e testNotices granted` según el estado del permiso de notificaciones.

Las pruebas usan respuestas meteorológicas ficticias. Los nombres de ejemplo y las ubicaciones simuladas pertenecen a los tests.

## Datos y atribución

- La [foto de la demo](https://commons.wikimedia.org/wiki/File:Lake_Mountain_Landscape.jpg) es de Bonnie Moreland y está disponible bajo [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/).
- Los estados y las previsiones proceden de [Open-Meteo](https://open-meteo.com/). Ámbar traduce y resume los valores.
- El índice mundial de localidades se genera a partir de [GeoNames](https://www.geonames.org/export/). Descarga [cities5000.zip](https://download.geonames.org/export/dump/cities5000.zip) y ejecuta `python3 tools/weather_places.py /ruta/cities5000.zip`. El script filtra las localidades, normaliza los nombres y redondea sus posiciones.
- El índice municipal utiliza las [unidades administrativas del IGN](https://api-features.ign.es/collections/administrativeunit). Obra derivada de BDLJE CC-BY 4.0 ign.es. El script simplifica los contornos y conserva los nombres municipales. Para regenerarlo, instala Shapely 2 en un entorno de Python 3 y ejecuta `python3 tools/weather_municipalities.py /ruta/fuera/del/proyecto --download`. Para reutilizar las páginas ya descargadas, omite `--download`.

Los datos se distribuyen con atribución [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Los dos índices ya están incluidos en el proyecto. El teléfono los consulta sin conexión.
