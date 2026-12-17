# session-discovery-linking Specification

## Purpose

Permite que un dispositivo Android cree una sala local sin Internet y que otros celulares o tablets se vinculen por NFC, código QR, red local o ingreso manual.

## Requirements

### Requirement: Host local session creation
El dispositivo Host Android SHALL crear y mantener una sala de audio sobre la red Wi-Fi compartida o su propio Hotspot sin requerir acceso a Internet, exponiendo un enlace local de ingreso con token de sesión, seleccionando automáticamente un puerto libre si el puerto predeterminado está ocupado y conservando la sala activa aunque la pantalla del Host se apague o se creen salas sucesivas.

#### Scenario: Sala creada correctamente en red local sin Internet
- **WHEN** el usuario inicia una sesión como Host mientras el dispositivo tiene una IP local de Wi-Fi o Hotspot
- **THEN** el sistema inicia la sala local con un token de sesión y permanece en la pantalla de sala activa lista para recibir dispositivos sin regresar inesperadamente a la pantalla inicial

#### Scenario: Intento de crear sala sin red local activa
- **WHEN** el usuario intenta iniciar una sesión como Host sin conexión Wi-Fi ni Hotspot activo
- **THEN** el sistema informa que se requiere activar Wi-Fi o Hotspot local antes de abrir la sala

#### Scenario: Puerto local predeterminado ocupado al crear o recrear sala
- **WHEN** el usuario crea o vuelve a abrir una sala como Host mientras el puerto local predeterminado aún está en uso
- **THEN** el sistema enlaza automáticamente el siguiente puerto libre disponible y publica el enlace de ingreso actualizado, o muestra un mensaje de error claro si ningún puerto pudo abrirse

#### Scenario: Cierre desde la notificación frente a reinicio interno de sesión
- **WHEN** el usuario pulsa detener la sala desde la notificación persistente del sistema
- **THEN** el sistema cierra la sesión activa y regresa a la pantalla inicial, mientras que las limpiezas internas previas a iniciar una nueva sala no cancelan la sala recién abierta

### Requirement: NFC tap-to-join for Android and Web guests
Cuando el Host muestra la pantalla de sala activa en primer plano y cuenta con NFC habilitado, SHALL emular una etiqueta NFC estándar con el enlace de ingreso para unir directamente a otro Android con la app en modo de unión o abrir el reproductor Web en el navegador de un Android desbloqueado sin la app.

#### Scenario: Unión directa entre dos dispositivos con la app Android
- **WHEN** un teléfono cliente con la app abierta en pantalla de unión se acerca por NFC al Host con sala activa
- **THEN** la app cliente intercepta el enlace local sin abrir el navegador y establece conexión directa con la sala

#### Scenario: Apertura automática en navegador para invitado sin la app
- **WHEN** un teléfono Android desbloqueado sin la app instalada se acerca por NFC al Host con sala activa
- **THEN** el sistema operativo lee el enlace de la etiqueta NFC emulada y abre la pantalla de ingreso Web en el navegador

#### Scenario: Dispositivo sin hardware o permiso NFC disponible
- **WHEN** el Host o el cliente no disponen de NFC activo en el dispositivo
- **THEN** la sala permanece operativa indicando que NFC no está disponible sin bloquear la unión por QR, red local o IP manual

### Requirement: QR code and manual fallback linking
El Host SHALL presentar un código QR con el enlace de ingreso y la información textual de dirección IP local y puerto para permitir que tablets sin NFC, invitados desde navegador móvil o usuarios sin cámara se unan mediante escaneo o ingreso manual.

#### Scenario: Ingreso exitoso escaneando el código QR
- **WHEN** un invitado escanea el código QR del Host desde la app cliente o la cámara de su dispositivo en la misma red
- **THEN** el cliente abre la sesión del Host y completa la autenticación con el token de la sala

#### Scenario: Ingreso mediante dirección y puerto manuales
- **WHEN** un cliente introduce manualmente la dirección local y puerto mostrados por el Host junto con un enlace válido
- **THEN** el sistema valida la conexión y registra al dispositivo dentro de la sala activa

### Requirement: Local network room discovery
La app Android en modo cliente SHALL anunciar y detectar automáticamente salas activas dentro de la misma subred local, presentándolas en una lista seleccionable con el nombre de la sala para unirse con un toque.

#### Scenario: Detección automática de sala en la misma subred
- **WHEN** el usuario abre la pantalla de unión en un cliente Android conectado a la misma red Wi-Fi que el Host
- **THEN** la sala activa aparece listada automáticamente y permite conectarse al seleccionarla

#### Scenario: Subred que bloquea descubrimiento automático
- **WHEN** el router o Hotspot impide el descubrimiento local en la subred
- **THEN** el cliente mantiene disponibles de forma inmediata las opciones de NFC, escaneo QR e ingreso manual

### Requirement: Live session peer roster and lifecycle
El Host SHALL asignar y conservar un identificador lógico por dispositivo, actualizar en tiempo real la lista de participantes conectados (distinguiendo clientes Android y Web) y notificar a todos los participantes cuando un miembro entra, sale o el Host cierra la sala.

#### Scenario: Actualización en vivo de participantes al unirse o desconectarse
- **WHEN** un cliente completa el ingreso a la sala o pierde la conexión de red
- **THEN** tanto el Host como los clientes conectados actualizan la lista visible y el estado de disponibilidad del dispositivo

#### Scenario: Cierre de sala por parte del Host
- **WHEN** el Host finaliza la sesión activa
- **THEN** los clientes conectados reciben notificación de cierre y detienen la reproducción local asociada a esa sala
