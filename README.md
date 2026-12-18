# Ámbar

Cinco widgets para Android 12 o posterior, con un diseño que se adapta al espacio disponible. Puedes cambiar el color, la opacidad, la escala y el nivel de detalle de cada widget por separado.

**Instala la APK firmada desde la sección Releases de este repositorio.** La app se entrega sin cuentas, servidores ni entidades. Puedes usar el reloj y el calendario sin configurar Home Assistant.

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

## Conexiones opcionales

### Home Assistant

Introduce el origen HTTPS de tu servidor, con puerto si lo necesitas. Omite las rutas, los parámetros y las credenciales. Para abrir una vista concreta, añade su ruta en **Ruta del panel**. Ámbar intenta abrir la aplicación Companion y, si no está disponible, utiliza el navegador.

Añade al menos una entidad con el formato `dominio.identificador`. Para el tiempo puedes usar una entidad meteorológica o un sensor de temperatura. Si quieres ver más lecturas, despliega los grupos de energía, dispositivos e incidencias. Los campos de atributo permiten leer varios valores de una misma entidad.

Pulsa **Guardar** y después **Vincular**. Autoriza el acceso desde tu servidor en el navegador. Ámbar mantiene su propia sesión, independiente de Companion. Para cambiar el servidor, cierra la sesión de Ámbar antes de editar las conexiones.

Casa y Tiempo comparten una actualización periódica de 30 minutos cuando hay una sesión vinculada y al menos uno de esos widgets. Android puede aplazarla por ahorro de batería, reposo o falta de red. También puedes actualizar manualmente.

### Dot

El acceso directo requiere la app de ChatGPT. Puedes guardar un enlace HTTPS con la ruta `/dots`. Si lo dejas vacío o la app no reconoce el enlace, Ámbar intenta abrir ChatGPT. El inicio de voz depende de la versión y de las funciones disponibles en tu cuenta.

## Privacidad

- Los 23 campos de conexión empiezan vacíos. Los valores se guardan en el dispositivo y se cifran con claves de Android Keystore. La aplicación excluye esos datos de la copia de seguridad y de la transferencia entre dispositivos.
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
