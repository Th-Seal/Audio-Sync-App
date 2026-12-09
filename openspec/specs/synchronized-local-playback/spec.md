# synchronized-local-playback Specification

## Purpose

Coordina la sincronía de reloj, pre-carga y reproducción simultánea de archivos de audio locales desde el Host hacia dispositivos Android y clientes Web en red local.

## Requirements

### Requirement: Host local audio file selection and serving
El Host SHALL permitir seleccionar archivos de audio almacenados localmente (`MP3`, `WAV`, `AAC/M4A`, `FLAC` u `OGG`) y servir la pista activa por la red local únicamente a los clientes autenticados con el token de la sala.

#### Scenario: Selección de pista local válida en el Host
- **WHEN** el usuario selecciona una pista de audio local en el Host mientras existe una sala activa
- **THEN** el sistema publica los metadatos y la URL local de la pista a los clientes conectados para iniciar la preparación

#### Scenario: Pista local inaccesible o no soportada
- **WHEN** el archivo seleccionado no puede leerse o no corresponde a un formato de audio reproducible
- **THEN** el Host muestra un mensaje de error claro y conserva el estado previo de reproducción sin bloquear la sala

### Requirement: Client audio pre-buffering before playback
Cada cliente conectado SHALL pre-cargar la pista activa antes de marcarse como listo para reproducir de forma sincronizada, y el cliente Web SHALL guiar al usuario con un toque de activación cuando el navegador exija interacción previa para emitir audio.

#### Scenario: Pre-carga completa en cliente Android o Web
- **WHEN** un cliente recibe el anuncio de una nueva pista con audio habilitado
- **THEN** descarga y prepara el audio localmente y notifica al Host su estado listo para reproducir

#### Scenario: Bloqueo de reproducción automática en navegador Web
- **WHEN** un invitado abre la sala en un navegador Web con política de bloqueo de audio automático
- **THEN** la interfaz Web solicita un toque explícito para habilitar el audio antes de participar en la reproducción sincronizada

### Requirement: Network clock synchronization across peers
El Host y cada cliente conectado SHALL intercambiar periódicamente mensajes de medición de ida y vuelta para calcular el desfase de reloj respecto al reloj del Host, filtrando muestras con latencia atípicamente alta.

#### Scenario: Calibración de reloj de red al ingresar a la sala
- **WHEN** un cliente establece conexión de control con el Host
- **THEN** ejecuta una ráfaga inicial de mediciones de tiempo y calcula su desplazamiento de reloj antes de iniciar audio

#### Scenario: Pico temporal de latencia Wi-Fi durante la sesión
- **WHEN** una medición periódica de tiempo presenta una latencia de ida y vuelta sustancialmente mayor al mínimo reciente
- **THEN** el sistema descarta la muestra atípica y evita saltos bruscos en la estimación de reloj

### Requirement: Coordinated playback and drift control
El Host SHALL programar el inicio de reproducción en una marca de tiempo futura suficiente para que el propio Host y los clientes listos preparen el decodificador de audio antes del instante objetivo y comiencen en el mismo punto de la pista, coordinando pausa, salto de posición y corrección continua de deriva sin provocar cortes audibles durante el arranque o estabilización inicial.

#### Scenario: Inicio simultáneo tras completar pre-carga
- **WHEN** el usuario presiona reproducir en el Host con la pista seleccionada
- **THEN** el Host envía la marca de tiempo objetivo y la posición inicial, y cada dispositivo prepara el flujo de audio antes de ese instante para iniciar la pista sincronizada y sin saltos iniciales

#### Scenario: Pausa y cambio de posición coordinados
- **WHEN** el usuario pausa la pista o mueve la barra de progreso en el Host
- **THEN** todos los dispositivos vinculados pausan o reposicionan la reproducción de forma coordinada según el comando del Host

#### Scenario: Deriva acumulada durante reproducción prolongada
- **WHEN** el motor de reproducción de un dispositivo se desvía de la posición esperada respecto al reloj maestro una vez superada la ventana inicial de estabilización
- **THEN** el sistema corrige la deriva suavemente mediante micro-ajuste de velocidad y evita reiniciar abruptamente la pista por latencias transitorias de arranque o buffering, recurriendo al salto directo únicamente si persiste una desincronización real superior al umbral configurado

#### Scenario: Pistas con cambio dinámico de frecuencia de muestreo al decodificar
- **WHEN** el formato de salida PCM decodificado difiere de la tasa de muestreo declarada en la cabecera del contenedor (por ejemplo pistas AAC con extensión SBR/HE-AAC)
- **THEN** el motor de reproducción adapta la salida de audio y el cálculo de posición a la tasa real decodificada sin distorsionar el progreso ni disparar re-sincronizaciones falsas

### Requirement: Decoupled audio transport boundary
El sistema SHALL separar el contrato de obtención y preparación de audio de la capa de reloj de sesión y calibración de retrasos para soportar en versiones futuras fuentes de streaming continuo sin alterar el protocolo de control ni la interfaz de calibración.

#### Scenario: Operación en v1 con archivos pre-cargados sobre el contrato desacoplado
- **WHEN** la sala reproduce una pista en v1 mediante pre-carga local de archivo
- **THEN** el reloj maestro, la lista de dispositivos y el registro de compensaciones operan únicamente a través de las marcas de tiempo y offsets definidos por el contrato común
