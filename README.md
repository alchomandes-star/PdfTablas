# LograBonos para Android

Adaptación nativa en Kotlin de la app de escritorio para revisar packing lists.
El proyecto está en `AndroidPdfTablas/` y se puede abrir con Android Studio.

## Funciones

- Abrir uno o varios PDF, CSV o Excel `.xlsx` usando el selector de archivos de Android.
- Cambiar entre modo oscuro y claro con el icono de tema; la elección se guarda
  sin cerrar las tablas abiertas. Oracle conserva su propia página y colores.
- Para CSV o XLSX con las columnas `Nro LPN`, `Codigo`, `Codigo Alternativo`,
  `Descrip Artíc`, `Un Empac` y `Und x Caja`, mostrar Código Alternativo,
  Código, Descripción, Nro Cajas y Nro Unids. Nro Cajas se calcula dividiendo
  Un Empac entre Und x Caja (hasta seis decimales); Nro Unids es Un Empac.
  Los códigos repetidos se agrupan sumando cajas y unidades; Nro Cajas muestra
  las cajas con tres decimales seguidas de Und x Caja entre paréntesis, sin
  sumar ese valor. Si un mismo código tiene descripciones, códigos alternativos
  o valores de Und x Caja diferentes, se informa el error.
  El primer LPN identifica la pestaña.
  El CSV debe estar codificado en UTF-8. En Excel se leen las hojas en su
  orden y las fórmulas deben tener un resultado guardado en el archivo.
  Si el archivo incluye «Estilo», se muestra entre «Código» y «Descripción».
- Escanear un código de barras o QR de LPN desde la pantalla principal para
  buscarlo en Oracle WMS, o seleccionar una imagen con el botón de galería.
  Antes de abrir la cámara o la galería se elige si se buscará con Excel o PDF.
  El botón «T» permite recortar una fotografía o imagen, leer su texto y seleccionar el
  que empiece por «ST»; después se muestra el recorte para revisar y editar el
  texto y elegir Excel o PDF
  para buscar el LPN. El reconocimiento de texto se realiza en el dispositivo.
  Los botones de cámara, galería y «T» también están disponibles en Oracle WMS
  con las mismas funciones que en la pantalla principal.
  Si la imagen contiene varios códigos se puede elegir uno. También se puede ingresar manualmente desde
  `Oracle WMS`. Si hace falta iniciar sesión, se muestra la página oficial;
  el botón «Oracle WMS» de esa pantalla vuelve a abrir la página principal.
  El botón «Móvil» o «PC» cambia la identificación del navegador y recarga
  la página; la vista elegida se conserva y no se cambia durante una búsqueda o descarga.
  La búsqueda y la exportación se realizan sin mostrar Oracle mientras se usa
  la app. La lupa en Oracle permite elegir Excel o PDF con sus iconos. Excel
  abre Cartones, busca el LPN y exporta y carga el CSV nuevo. PDF busca el LPN,
  toca una celda del resultado,
  comprueba que «Lista Empaque» esté habilitado y avanza por la barra de
  Cartones hasta pulsarlo; después oculta Oracle, descarga el PDF y lo abre
  en la app.
  Durante la búsqueda se muestran el icono de descarga, el formato y el código
  sin paréntesis; los dígitos después de «ST» alternan rojo y azul en pares;
  la X permite cancelarla.
  La papelera junto a «Abrir archivo» elimina las descargas PDF y CSV de WMS
  guardadas por la app tras dos confirmaciones; conserva los archivos fuera de
  esa carpeta y las pestañas ya abiertas. Las descargas en curso no se borran.
  Antes de buscar, se restablece el zoom inicial de Oracle; también se puede
  hacer manualmente con el botón «Zoom», sin recargar la página.
  Al escanear otro LPN, la búsqueda anterior se cancela y comienza la nueva;
  cancelar la cámara o la selección de imagen mantiene la búsqueda que ya estaba en curso.
  La automatización depende de que Oracle mantenga sus controles de página;
  la contraseña no se guarda en la app. El escáner requiere Google Play Services.
- Extraer las siete columnas del packing list: código, código alternativo,
  estilo, descripción, número de cajas, paquetes y unidades, incluso cuando
  las cantidades de cajas y paquetes aparecen muy juntas.
- Cada pestaña conserva su propia posición vertical y el orden elegido para sus filas.
  Al cambiar de centrado se mantiene la fila visible en la misma posición aproximada.
  Las pestañas del mismo LPN ajustan sus columnas a un ancho común para
  mantener una presentación similar entre PDF y Excel.
- Los archivos abiertos o descargados de Oracle incluyen en la app una columna
  editable «Faltantes» junto a «Nro Cajas», sin modificar el archivo original.
  Los valores se mantienen mientras la tabla esté abierta. El botón «Faltantes»
  centra las cuatro columnas; el casillero aparece al ingresar valores y filtra esas filas.
- Buscar palabras sin distinguir mayúsculas ni tildes; todas las palabras de
  la búsqueda deben aparecer en la fila. La X borra el texto de búsqueda.
  La tuerca permite elegir todas las
  columnas o una selección, que se conserva entre sesiones y se aplica a todas
  las tablas; las columnas que no existan en una tabla no se buscan.
  El contador y las flechas `↑/↓` junto
  al campo recorren resultados en el orden visible (también al ordenar) y
  desplazan la tabla hasta su fila y columna; `Fijar` centra Estilo, Descripción
  y Nro Cajas, o Código cuando no hay Estilo. Al volver a pulsar el botón de
  centrado activo se permite el desplazamiento lateral. Los archivos se abren
  fijados por defecto y cada pestaña conserva su selección. Al cambiar el ancho
  disponible se reajusta el centrado; si la tabla está fijada,
  también se recalcula el zoom. Las tablas más estrechas
  que la pantalla se muestran centradas.
  En tablet, `Fijar` y `Faltantes` ensanchan solo sus columnas centradas sin
  agrandar automáticamente el texto ni las filas; los datos se alinean al centro;
  `Full` ajusta todas las columnas a la pantalla y permite desplazarse y usar el zoom.
  Cada archivo nuevo o descarga de LPN se abre en `Fijar`. Al desactivar
  `Fijar` o `Faltantes` en tablet, se activa `Full`.
- Resaltar en amarillo la coincidencia actual y en celeste las demás; marcar
  celdas con un check visible y deshacer marcas. Al abrir una celda se puede
  seleccionar su texto o copiarlo con «Copiar». «Borrar» permite elegir entre
  borrar las marcas o los datos de «Faltantes» de la tabla abierta, con confirmación.
- Ordenar por cualquier encabezado y mostrar solo las filas coincidentes.
- Filtrar para ver solo las filas buscadas, marcadas o no marcadas; `Marcados` y
  `No marcados` son excluyentes entre sí, y `No marcados` puede combinarse con
  `Faltantes` para mostrar únicamente filas sin marcar que tengan faltantes.
  Un icono de embudo indica cuándo hay filtros activos.
- Al tocar una celda de `Codigo`, `Estilo` o `Codigo Alternativo`, mostrar su
  código de barras Code 128. Mantener pulsadas varias celdas de una misma columna
  para seleccionarlas; se resaltan y se pueden copiar juntas desde el menú.
- Usar los botones Verde, Rojo y Amarillo a la derecha de `Borrar` para
  filtrar por el número principal de cajas; se pueden combinar varios colores.
- Interfaz adaptable a celular, tabla usando el espacio restante y barra de
  búsqueda fija abajo, visible sobre el teclado; desplazamiento vertical/horizontal
  y zoom con pellizco o botones `−/+`.
  La app se mantiene en orientación vertical.
- Usar el código junto a «Carton Empacado» como identificador de cada packing
  list, sin mostrar el nombre del archivo; cambiar de tabla o cerrarla con `×`.
- Mostrar el total «NC» en el encabezado de la columna de cajas; si no está
  disponible, se conserva el título «Nro Cajas».
- Colorear el valor principal de «Nro Cajas» (sin contar los paréntesis):
  1–3 verde, 4–7 amarillo y 8 o más rojo.
- Al abrir o fijar un PDF, ajusta el zoom para centrar Estilo, Descripción y
  Nro Cajas completas en pantalla. Con una búsqueda activa se centra la
  coincidencia; al fijar, mantiene esas columnas a la vista. Desliza
  lateralmente cuando esté desfijado para consultar las columnas restantes.
- Celdas en una sola línea, excepto Descripción, que conserva hasta dos; las
  columnas se ensanchan según el contenido completo y se desplazan
  horizontalmente. `Fijar`, en la franja inferior derecha, bloquea el
  desplazamiento horizontal con las tres columnas de trabajo centradas;
  pulsarlo de nuevo restaura el desplazamiento lateral sin cambiar el zoom.
- Aparece como opción para abrir archivos PDF desde otras apps, como Chrome,
  y carga el documento recibido.

## Abrir y compilar

Abre la carpeta `AndroidPdfTablas` en Android Studio y deja que Gradle resuelva
el plugin Android y `pdfbox-android`. Compila e instala en un dispositivo o
emulador Android 6.0 (API 23) o posterior.

La app procesa PDF con texto seleccionable. Los PDF escaneados como imágenes
necesitarían OCR, que no está incluido. La extracción está orientada al formato
de packing list de siete columnas del ejemplo; documentos con otro diseño
pueden requerir otro perfil de extracción.

El APK de depuración se genera desde Android Studio con **Run** o con la tarea
Gradle `:app:assembleDebug`.

Para instalarla en un teléfono, copia `app/build/outputs/apk/debug/app-debug.apk`
al dispositivo y ábrelo para instalar. Android puede pedir permiso para instalar
apps desde esa fuente. Después aparecerá **LograBonos** en la lista de apps.
Al abrir un PDF descargado, selecciónala en **Abrir con**; puedes elegir
**Siempre** si quieres que Android la use automáticamente para esos PDF.
