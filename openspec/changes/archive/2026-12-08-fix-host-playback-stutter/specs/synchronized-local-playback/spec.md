# Spec Delta

## MODIFIED Requirements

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
