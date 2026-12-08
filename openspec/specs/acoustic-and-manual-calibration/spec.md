# acoustic-and-manual-calibration Specification

## Purpose

Permite auto-sincronizar los dispositivos mediante el micrófono del Host ("El Host Escucha") y realizar ajustes manuales finos (-/+ ms) en vivo con memoria por dispositivo.

## Requirements

### Requirement: Host-listening acoustic auto-calibration
El Host SHALL orquestar una ronda automática secuencial donde él mismo y cada cliente conectado (Android o navegador Web) emiten una señal acústica de prueba grabada en un único flujo por el micrófono del Host, calculando el desfase físico relativo sin requerir micrófono en los clientes y usando mensajes extensibles compatibles con futura escucha cruzada.

#### Scenario: Auto-calibración exitosa en dispositivos Android y Web
- **WHEN** el usuario inicia la auto-calibración acústica en el Host con al menos un cliente listo
- **THEN** el Host graba las emisiones secuenciales, calcula la diferencia relativa de llegada respecto a su propia emisión y aplica el offset automático resultante a cada dispositivo confiable

#### Scenario: Permiso de micrófono no concedido en el Host
- **WHEN** el usuario solicita la auto-calibración acústica sin haber otorgado permiso de micrófono al Host
- **THEN** el Host solicita el permiso necesario y, si es rechazado, mantiene operativos los controles manuales sin alterar las compensaciones existentes

### Requirement: Acoustic signal reliability and user feedback
El Host SHALL verificar la confiabilidad de cada detección acústica frente al ruido ambiente antes de modificar la compensación de un dispositivo, descartando lecturas ambiguas e informando qué dispositivo requiere repetir la prueba o ajustar el volumen.

#### Scenario: Señal no confiable por ruido ambiente o volumen bajo
- **WHEN** la emisión de un dispositivo durante la auto-calibración no supera el umbral mínimo de claridad sobre el ruido de fondo
- **THEN** el Host conserva el offset anterior de ese dispositivo y muestra un aviso indicando que se acerque el equipo o se aumente su volumen

### Requirement: Bidirectional manual offset adjustment
El sistema SHALL proporcionar controles de ajuste manual fino (`-10 ms`, `-1 ms`, `+1 ms`, `+10 ms` y barra deslizante) disponibles tanto en el panel mezclador del Host como en la pantalla de cada cliente, manteniendo el valor sincronizado bidireccionalmente en tiempo real y permitiendo valores positivos y negativos.

#### Scenario: Ajuste de retraso desde el mezclador del Host
- **WHEN** el operador modifica el retraso de un dispositivo desde el Host usando botones de paso fino o barra deslizante
- **THEN** el Host actualiza el offset en vivo en ese dispositivo y muestra el nuevo valor en milisegundos en ambas pantallas

#### Scenario: Ajuste de retraso desde la interfaz de un cliente
- **WHEN** un participante toca los botones `- / +` en su propio dispositivo Android o Web
- **THEN** el cliente aplica el nuevo offset y notifica al Host para actualizar el valor en el mezclador central

### Requirement: Live smooth offset application
Cuando se modifica el offset de un dispositivo mientras hay reproducción activa, el motor de reproducción SHALL aplicar variaciones pequeñas mediante ajuste gradual de velocidad para evitar cortes o chasquidos y recurrir a reposicionamiento directo solo cuando la variación supere el umbral suave.

#### Scenario: Ajuste fino menor durante reproducción activa
- **WHEN** el usuario aplica un cambio de `1 ms` o `10 ms` mientras la música está sonando
- **THEN** el reproductor converge suavemente al nuevo desplazamiento temporal sin detener el audio ni generar saltos abruptos

#### Scenario: Ajuste amplio de compensación
- **WHEN** se aplica un desplazamiento mayor al umbral de convergencia suave (por ejemplo tras una auto-calibración o un salto amplio)
- **THEN** el dispositivo reposiciona su punto de reproducción al tiempo objetivo exacto para alinearse de inmediato

### Requirement: Pairwise comparison and dry pulse test mode
El mezclador del Host SHALL ofrecer un modo de comparación por pares (silenciando temporalmente al resto de los participantes excepto el Host y el dispositivo seleccionado) y un modo de pulso seco de prueba para facilitar el retoque fino a oído sobre la base calibrada.

#### Scenario: Comparación aislada entre Host y un dispositivo
- **WHEN** el operador activa la opción de comparar sobre un dispositivo específico de la lista
- **THEN** los demás clientes conectados quedan silenciados temporalmente mientras el Host y el dispositivo seleccionado continúan sonando

#### Scenario: Activación del modo pulso seco de prueba
- **WHEN** el operador activa el modo de pulso seco desde la pantalla de calibración
- **THEN** los dispositivos emiten clics periódicos sincronizados reemplazando temporalmente la pista musical para revelar desfases residuales al oído

### Requirement: Per-device calibration persistence
El Host SHALL almacenar la última compensación configurada asociada al identificador persistente de cada dispositivo y restaurarla automáticamente cuando dicho dispositivo vuelva a conectarse en sesiones posteriores.

#### Scenario: Reconexión de un dispositivo previamente calibrado
- **WHEN** un celular o tablet que ya fue calibrado vuelve a unirse al mismo Host en una nueva sesión
- **THEN** el Host carga y aplica automáticamente su offset guardado como punto de partida manteniendo disponibles los ajustes `- / +`
