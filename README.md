# Ámbar

Cinco widgets redimensionables para Android 12 o posterior. Puedes ajustar el color, la opacidad, la escala y el nivel de detalle de cada widget por separado.

| Widget | Tamaño inicial | Qué muestra |
| --- | --- | --- |
| Hoy | 4 × 2 | Una semana, las próximas citas y un acceso a ChatGPT |
| Calendario | 5 × 6 | El mes y la agenda del día que selecciones |
| Reloj y Dot | 3 × 2 | La hora local y un acceso a ChatGPT |
| Mi casa | 3 × 4 | Temperatura, potencia, energía y estados de Home Assistant |
| Tiempo | 4 × 2 | Condiciones actuales y previsión diaria de Home Assistant |

## Compilar e instalar

Necesitas JDK 17, Gradle 9.5.0, Android SDK Platform 37 y Build Tools 37.0.0. Indica la ruta del SDK con `ANDROID_HOME` o con `sdk.dir` en `local.properties`.

Desde la raíz del proyecto, ejecuta estos comandos para generar el wrapper local y compilar la app.

~~~sh
gradle wrapper
./gradlew :app:assembleDebug
~~~

También puedes ejecutar las tareas directamente con `gradle`. El APK de depuración se genera en `app/build/outputs/apk/debug/app-debug.apk`. Para instalarlo en un dispositivo de desarrollo conectado, ejecuta `./gradlew :app:installDebug`. El identificador de aplicación es `dev.ambar.widgets`.

Abre Ámbar para añadir un widget o búscalo en el selector de widgets de Android. Concede acceso de lectura al calendario si quieres mostrar tus citas. Puedes ocultar los títulos desde los ajustes de cada widget.

## Personalizar las integraciones

La configuración es opcional. Con la plantilla vacía puedes usar el reloj, el calendario y el acceso a la app de ChatGPT. Para activar las integraciones, crea tu copia local de la plantilla en la raíz del proyecto.

~~~sh
cp ambar.properties.example ambar.local.properties
~~~

Edita el archivo en UTF-8 y vuelve a compilar. También puedes definir variables de entorno con los mismos nombres. Cada variable tiene prioridad sobre el archivo, incluso si su valor está vacío.

### Home Assistant

Define `AMBAR_HA_URL` y al menos una entidad. Usa el formato `dominio.identificador` para las entidades. Tras instalar la app, pulsa **Vincular Home Assistant** y autoriza el acceso desde el navegador.

| Ajuste | Valor |
| --- | --- |
| `AMBAR_HA_URL` | Origen HTTPS del servidor, con puerto opcional, sin rutas ni credenciales |
| `AMBAR_DASHBOARD_PATH` | Ruta del panel que se abre al tocar el widget, empezando por `/` |
| `AMBAR_TEMPERATURE_ENTITY` | Sensor de temperatura en °C |
| `AMBAR_POWER_ENTITY` | Sensor de potencia en W |
| `AMBAR_ENERGY_ENTITY` | Sensor de consumo en kWh |
| `AMBAR_ENERGY_ATTRIBUTE` | Atributo que contiene la energía. Déjalo vacío para usar el estado del sensor |
| `AMBAR_COUNTER_ENTITY` y `AMBAR_COUNTER_LABEL` | Contador y texto que lo identifica |
| `AMBAR_VACUUM_ENTITY` y `AMBAR_VACUUM_LABEL` | Estado del robot aspirador y su nombre |
| `AMBAR_ISSUES_ENTITY` y `AMBAR_ISSUES_LABEL` | Número de incidencias y su etiqueta |
| `AMBAR_WEATHER_ENTITY` | Entidad meteorológica con previsión diaria para Tiempo |

Las etiquetas admiten hasta 24 caracteres entre letras, números, espacios, guiones y guiones bajos. Los widgets consultan las entidades configuradas. Tiempo obtiene la previsión del servidor sin pedir la ubicación del teléfono.

### ChatGPT y Dot

Instala la app oficial de ChatGPT. Si quieres abrir Dot directamente, asigna a `AMBAR_DOT_URL` un enlace HTTPS compatible que termine en `/dots`, sin credenciales, parámetros ni fragmentos. Si el enlace está vacío o ChatGPT no lo reconoce, el acceso intenta abrir la aplicación. Puede hacer falta un toque adicional para iniciar una llamada.

## Privacidad

- Git ignora `ambar.local.properties`. Gradle incluye sus valores en el APK y se pueden extraer. Evita compartir compilaciones personalizadas si contienen direcciones o identificadores privados.
- No guardes contraseñas, tokens ni claves de firma en la plantilla, el archivo local o las variables de Ámbar. La app obtiene los tokens de Home Assistant mediante OAuth con PKCE y los cifra en el dispositivo con una clave de Android Keystore.
- La agenda consulta el calendario de Android en modo de lectura. Las vistas previas del selector usan datos ficticios.

## Pruebas

~~~sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
~~~

Para ejecutar las pruebas instrumentadas, conecta un dispositivo de pruebas o inicia un emulador y ejecuta `./gradlew :app:connectedDebugAndroidTest`. La compilación de distribución se genera sin firmar.
