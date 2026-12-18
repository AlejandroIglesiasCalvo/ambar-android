# Ámbar

Cinco widgets para Android 12 o posterior, con un diseño que se adapta al espacio disponible. Puedes cambiar el color, la opacidad, la escala y el nivel de detalle de cada widget por separado.

**Instala la APK firmada desde la sección Releases de este repositorio.** La app se entrega sin cuentas, servidores ni entidades. Puedes usar el reloj, el calendario y Tiempo sin configurar Home Assistant.

| Widget | Qué puedes hacer |
| --- | --- |
| Calendario | Toca un día para consultar su agenda. Desliza la lista para ver todas las citas. Una banda une los eventos de varios días. La vista amplia añade un acceso a Dot. |
| Hoy | Consulta la semana y las próximas citas. |
| Tiempo | Consulta la fecha, la temperatura y la previsión. Abre Dot o pulsa el indicador para actualizar. |
| Casa | Consulta los sensores que elijas. La vista amplia incluye potencia, energía, baterías e incidencias cuando hay datos disponibles. |
| Reloj y Dot | Consulta la hora y la fecha, abre las alarmas o accede a ChatGPT. |

## Primeros pasos

1. Descarga el archivo con extensión `.apk` de la última versión. Si quieres verificarlo, descarga también `SHA256SUMS` y ejecuta `sha256sum -c SHA256SUMS` en la carpeta de descarga.
2. Instala y abre Ámbar. Añade un widget desde la app o desde el selector de widgets de Android.
3. Para mostrar tus citas, concede el permiso de lectura del calendario. Puedes ocultar los títulos en los ajustes de cada widget.
4. Si necesitas datos de casa o un enlace a Dot, abre **Configurar conexiones**. Rellena solo los campos que vayas a utilizar y pulsa **Guardar**.

Las vistas previas usan ejemplos ficticios. Los widgets del escritorio muestran los datos de tu instalación.

## Tiempo local

Tiempo y la cabecera de Casa comparten la previsión de la zona del teléfono. Puedes utilizar Tiempo sin configurar Home Assistant. La consulta está desactivada de inicio.

1. Abre **Ámbar → Tiempo local → Configurar Tiempo** o toca la temperatura del widget.
2. Lee el aviso y pulsa **Usar ubicación precisa** o **Usar ubicación aproximada**. Confirma la opción en Android. Para pasar de aproximada a precisa, vuelve a pulsar **Usar ubicación precisa**. Si Android omite el aviso, abre **Permisos → Ubicación** en los ajustes de la aplicación y activa la precisión.
3. Con **Mientras se usa la aplicación**, toca el punto de Tiempo o la previsión de mañana en Casa para actualizar. La búsqueda precisa puede tardar unos 20 segundos. También puedes pulsar **Actualizar ahora**.
4. Si quieres que se actualice con la app cerrada, pulsa **Abrir ajustes de Android → Permisos → Ubicación → Permitir siempre** y vuelve a Ámbar. Android [gestiona ese permiso por separado](https://developer.android.com/develop/sensors-and-location/location/permissions/background). La frecuencia y la precisión se eligen por separado.
5. Pulsa **Desactivar y borrar previsión** para cancelar las consultas y borrar el dato local. Para retirar permisos, usa los ajustes de Android.

**Datos enviados.** Ámbar envía por HTTPS a [Open-Meteo](https://open-meteo.com/en/docs) la latitud y la longitud redondeadas a 0,01° con ubicación precisa o a 0,1° con aproximada, junto con los parámetros de la previsión. El servicio ve tu IP y [puede guardar registros hasta 90 días](https://open-meteo.com/en/terms). La aplicación usa la API gratuita para uso no comercial, sin clave. Revisa esas condiciones antes de usarla en una aplicación comercial.

**Nombre de la zona.** El teléfono identifica el municipio con un índice local de límites de España. En otras zonas busca una población cercana. El resultado depende de la señal y puede variar cerca de un límite municipal. La consulta meteorológica recibe únicamente la posición redondeada. Ámbar cifra la última previsión con su zona y hora. No guarda las coordenadas del móvil, el historial de ubicaciones ni las URL de las consultas.

**Actualización y consumo.** Ámbar pide una lectura puntual a Android. En modo preciso puede recurrir al GPS si las otras fuentes no bastan. Detiene la búsqueda cuando obtiene una lectura útil o vence el plazo. Con permiso en segundo plano y un widget de Tiempo o Casa vinculada, WorkManager programa una sola actualización meteorológica cada 30 minutos. Android puede aplazarla por reposo o ahorro de batería. La app descarta posiciones de más de 10 minutos y lecturas con incertidumbre superior a 20 km. Si falta señal, permiso o red, indica el problema. No muestra la previsión de casa como sustituta. A los 45 minutos solicita retirar la previsión caducada. Si Android retrasa el redibujado, el escritorio puede conservar la imagen anterior hasta la siguiente actualización.

## Conexiones opcionales

### Home Assistant

Introduce el origen HTTPS de tu servidor, con puerto si lo necesitas. Omite las rutas, los parámetros y las credenciales. Para abrir una vista concreta, añade su ruta en **Ruta del panel**. Ámbar intenta abrir la aplicación Companion y, si no está disponible, utiliza el navegador.

Añade al menos una entidad con el formato `dominio.identificador`. Si quieres ver más lecturas, despliega los grupos de energía, dispositivos e incidencias. Los campos de atributo permiten leer varios valores de una misma entidad.

Pulsa **Guardar** y después **Vincular**. Autoriza el acceso desde tu servidor en el navegador. Ámbar mantiene su propia sesión, independiente de Companion. Para cambiar el servidor, cierra la sesión de Ámbar antes de editar las conexiones.

Casa actualiza los sensores cada 30 minutos cuando hay una sesión vinculada, al menos una entidad y un widget de Casa. Esta tarea es independiente de Tiempo. Al actualizar desde la versión 1.5.0, se ignoran los dos antiguos campos meteorológicos. Si eran tus únicas entidades, añade un sensor para usar Casa o cierra la sesión. Android puede aplazarla por ahorro de batería, reposo o falta de red. También puedes actualizar manualmente.

### Dot

El acceso directo requiere la app de ChatGPT. Puedes guardar un enlace HTTPS con la ruta `/dots`. Si lo dejas vacío o la app no reconoce el enlace, Ámbar intenta abrir ChatGPT. El inicio de voz depende de la versión y de las funciones disponibles en tu cuenta.

## Privacidad

- Los 21 campos de conexión empiezan vacíos. Los valores se guardan en el dispositivo y se cifran con claves de Android Keystore. La aplicación excluye esos datos de la copia de seguridad y de la transferencia entre dispositivos.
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

Ejecuta `WeatherRenderTest` exclusivamente en un emulador Android desechable x86_64 sin cuentas. Cada caso usa el argumento `mockWeather` con uno de estos valores.

- `denied` comprueba el rechazo sin permisos de ubicación.
- `enabled` requiere ubicación aproximada, permiso en segundo plano y la operación de simulación de ubicaciones habilitada para la app. Simula dos trayectos y prueba lecturas caducadas, falta de red y ausencia de posición.
- `schedule` requiere los permisos anteriores y la vinculación de widgets de prueba. Comprueba el intervalo de 30 minutos y la cancelación al desactivar Tiempo.
- `precise` requiere también ubicación precisa. Simula un GPS válido y dos proveedores poco fiables. Comprueba el municipio, el redondeo de la consulta y las dos superficies.

Las pruebas usan respuestas meteorológicas ficticias. Los nombres de ejemplo y las ubicaciones simuladas pertenecen a los tests.

## Datos y atribución

- Los estados y las previsiones proceden de [Open-Meteo](https://open-meteo.com/). Ámbar traduce y resume los valores.
- El índice mundial de localidades se genera a partir de [GeoNames](https://www.geonames.org/export/). Descarga [cities5000.zip](https://download.geonames.org/export/dump/cities5000.zip) y ejecuta `python3 tools/weather_places.py /ruta/cities5000.zip`. El script filtra las localidades, normaliza los nombres y redondea sus posiciones.
- El índice municipal utiliza las [unidades administrativas del IGN](https://api-features.ign.es/collections/administrativeunit). Obra derivada de BDLJE CC-BY 4.0 ign.es. El script simplifica los contornos y conserva los nombres municipales. Para regenerarlo, instala Shapely 2 en un entorno de Python 3 y ejecuta `python3 tools/weather_municipalities.py /ruta/fuera/del/proyecto --download`. Para reutilizar las páginas ya descargadas, omite `--download`.

Los datos se distribuyen con atribución [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Los dos índices ya están incluidos en el proyecto. El teléfono los consulta sin conexión.
