# Eficiencias por decidir: DSD

Ideas para que reproducir DSD cueste menos, pensadas para teléfonos de recursos limitados. **Nada de
esto está implementado ni decidido**; es la lista para elegir después. Escrito con el motor 0.20.0.

- **Parte 1**: cómo activar «DSD ligero» y «DSD en f32» (ya existen): a mano o automático.
- **Parte 2**: cinco optimizaciones del código.
- **Parte 3**: qué medir para decidir.

Las cifras son de una PC x86 (contenedor compartido, con ruido). Sirven para comparar una opción con
otra, no para saber cuánto rinde un teléfono.

## Lo que ya hay

La conversión tiene tres etapas (`motor/src/dsd.rs`): **A** pasa los bits a muestras con tablas,
**B** baja la frecuencia a la mitad (solo de DSD128 para arriba) y **C** es el filtro fino. Después,
el remuestreador lleva el resultado a la frecuencia del mezclador.

| Ajuste | Qué ahorra | Qué cuesta |
|---|---|---|
| «DSD en f32» | Las etapas B y C | Diferencia bajo −130 dBFS. La frecuencia no cambia |
| «DSD ligero» | La mitad de la etapa C y buena parte del remuestreo (SoXR Muy alta: 128× → 209× tiempo real) | Salida a 176.4 / 192 kHz. Lo que se pliega sobre 0–30 kHz queda a −116.6 dB o menos |

Hoy son dos interruptores marcados `TEMPORAL`, apagados por defecto.

---

# Parte 1 · Cómo activarlos: dos formas

## Forma A: a mano

El usuario decide con un interruptor. Es lo que hay hoy, con mejor presentación.

**Implementación**
1. Rediseñar las dos filas de `AjustesSonido` (`PantallaAjustes.kt`) y quitar `TEMPORAL`. Una opción:
   una sola fila, «Ahorro en DSD», que encienda los dos; a un usuario «f32» no le dice nada.
2. Nada que cambiar en el motor: `nativeOpcionesDsd` ya manda los ajustes al abrir cada pista.

**A favor:** está casi hecha, es predecible y nada cambia sin que el usuario lo pida.
**En contra:** quien tiene un teléfono modesto oye cortes y no sabe que existe el ajuste.

## Forma B: automática

La app enciende el ahorro cuando el teléfono no da abasto con el DSD, y lo recuerda.

**Regla propuesta** (los umbrales son un punto de partida; se ajustan con la Parte 3)

| Lo que se ve en la pista DSD | Qué se hace |
|---|---|
| `factor_tiempo_real_min` ≥ 3 y sin subdesbordamientos | Nada |
| `factor_tiempo_real_min` < 3, con 10 s o más ya decodificados | «DSD en f32» para las siguientes |
| Sigue < 3 con f32, o hubo un subdesbordamiento del motor | Los dos ajustes para las siguientes |

- f32 va primero porque no cambia la frecuencia de salida.
- Se guarda **por tasa** (DSD64, 128, 256, 512): que DSD256 no alcance no dice nada de DSD64.
- No se quita solo. Así no va y viene; se borra al elegir otra cosa en Ajustes.
- No cuentan los subdesbordamientos de una búsqueda ni los de una pausa.

**Implementación**
1. **Motor**: agregar a `foto_ligera` (`sesion.rs`) lo mínimo de la sección `dsd`: tasa, modo,
   precisión, `factor_tiempo_real_min` y `subdesbordamientos_motor`. La app sondea esa foto; la
   completa solo la pide mientras graba un diagnóstico.
2. **App**: una función pura, por ejemplo `AhorroDsd.decidir(tasa, factorMin, subdesbordamientos,
   actual)`, con sus pruebas. La llama el sondeo de `ReproductorNepantla`; el resultado se guarda en
   `nepantla_ajustes` por tasa.
3. **Envío**: `mandarOpcionesDsd` no sabe la tasa antes de abrir el archivo. Lo más simple es mandar
   al motor la tabla por tasa y que `dsd::abrir_con` elija al leer la cabecera.
4. **Ajustes**: tres opciones, «Automático», «Siempre» y «Nunca». «Automático» es A y B juntas.
5. **Diagnóstico**: un evento (`AHORRO_DSD_ACTIVADO`) con la causa, y la sección `dsd` diciendo si el
   modo lo eligió el usuario o la app.

**Cuidados**
- **La canción que suena no cambia**: el ajuste se aplica al abrir. La primera que no alcance puede
  tener cortes. Si se quiere evitar, se puede reabrir en su posición con `reaplicarConfiguracion`,
  que ya existe para el remuestreo, a cambio de un fundido corto. Hacerlo una vez por canción como
  máximo.
- **Gapless**: pasar de 352.8 a 176.4 kHz entre dos pistas reinicia el remuestreador
  (`continuar_remuestreo` exige la misma frecuencia), así que esa única frontera no es continua. Con
  f32 no pasa.
- **La siguiente puede estar ya preparada** con el ajuste anterior; el cambio se nota una después.
- **El factor mide solo el decodificador**, no el remuestreo. Un teléfono puede ir justo por el
  remuestreo y tener buen factor: por eso cuentan también los subdesbordamientos.

**A favor:** ayuda a quien lo necesita sin que tenga que saberlo.
**En contra:** más código y pruebas, y la calidad cambia sin que el usuario lo pida (hay que decirlo).

## Recomendación

Forma B con las tres opciones, **si** las mediciones muestran que hay teléfonos que no alcanzan. Si
hasta uno modesto pasa de 3× con DSD256, basta la forma A, o ninguna.

---

# Parte 2 · Optimizaciones del código

| # | Qué | Cambia el sonido | Medido (PC) | Ayuda a | Riesgo |
|---|---|---|---|---|---|
| 1 | Etapa B sin trabajo de más | No, bit a bit | −38 % de B en f64, −45 % en f32 | DSD128 y más | Bajo |
| 2 | Lecturas más grandes | No | Sin medir | DSF, sobre todo DSD256 | Medio |
| 3 | Hilos: reutilizarlos o usar 1 | No | 1 o 2 hilos: misma CPU en DSD128/256; en DSD64, 2 gastan más | Batería | Medio |
| 4 | Etapa A en f32 | Mínimo | Sin medir | Procesadores con poca caché | Medio |
| 5 | Análisis de ReplayGain ligero + f32 | No se oye | La mitad de conversión; 0.005 LUFS | Analizar bibliotecas con DSD | Bajo |

## 1. Etapa B sin trabajo de más

`etapa_media_banda` separa las muestras en pares e impares, pero en cada llamada usa solo un grupo.
Basta llenar ese y avanzar de 2 en 2. En la conversión completa serían entre 10 y 15 % menos en
DSD128 y DSD256 (calculado del peso de B, no medido). No necesita ajuste: sale lo mismo.

Prototipo, ya comparado bit a bit con la versión actual (f64 y f32, entradas pares e impares):

```rust
fn etapa_media_banda<T: Muestra>(impares: &[T], centro: T, n: usize, trabajo: &[T], entradas: usize,
    indice: &mut u64, fase: &mut Vec<T>, salida: &mut Vec<T>) {
    salida.clear();
    fase.clear();
    // Primera entrada que da salida: la de índice global impar
    let q0 = ((*indice + 1) & 1) as usize;
    fase.extend(trabajo[q0 + 1..].iter().step_by(2));
    let medio = (n - 1) / 2;
    let (mut q, mut j) = (q0, 0);
    while q < entradas {
        salida.push(T::punto(impares, &fase[j..j + impares.len()]) + centro * trabajo[q + medio]);
        q += 2;
        j += 1;
    }
    *indice += entradas as u64;
}
```

`Canal::fases` pasa de `[Vec<T>; 2]` a `Vec<T>`; hay que ajustar `perfil_etapas`, que la llama
directo. **Prueba:** la huella de la salida (DSD64 a DSD512, DSF y DFF, 1 y 2 hilos, con y sin buscar)
igual que antes.

## 2. Lecturas más grandes

`Dsd::leer` pide un grupo de bloques DSF por vez: 8 KB en estéreo, unas 340 lecturas por segundo en
DSD256. Se puede leer de una vez lo de toda la vuelta (`BYTES_POR_VUELTA`, 64 KB por canal) y repartir
los bloques desde memoria.

**Cuidados:** el corte de archivos incompletos (`cortar_en`) y el reintento tras un error
(`leer_o_reintentar`) cuentan con que cada lectura es un grupo. Mantener el límite de 8 MiB por grupo.
**Pruebas:** cortados, hostiles y `pruebas_lectura` sin cambios. **Decidir:** solo si en un teléfono la
lectura pesa (`metricas.lectura.ms` frente a `metricas.decodificacion.ms`).

## 3. Hilos

Con 2 hilos, `Dsd::procesar` crea y termina uno en cada vuelta (unos 5 por segundo en DSD64, 21 en
DSD256). Dos caminos:

- **a) Usar 1 hilo cuando alcance**: 1 en DSD64 y DSD128, 2 en DSD256 y DSD512, con `fijar_hilos`, que
  ya existe. Es un cambio de una línea en `Dsd::nuevo`.
- **b) Un hilo fijo** que viva con el conversor y reciba el trabajo por un canal. Evita crearlo cada
  vez, pero agrega ciclo de vida: cerrarlo al soltar la pista y propagar sus pánicos.

Primero a). b) solo si un teléfono necesita los 2 hilos y crearlos pesa.

## 4. Etapa A en f32

Es del 30 al 46 % del tiempo. Sus tablas pasarían de 44 a 22 KB en DSD256 (de 38 a 19 en DSD64); en
núcleos con 32 KB de caché de datos, hoy no caben. Iría dentro de «DSD en f32», no como ajuste nuevo.

`Filtros::tablas` pasa a `Vec<[T; 256]>` y `etapa_a` a genérica. El silencio debe seguir dando 0.0
exacto: la resta del valor de silencio se hace en f64 y se convierte después, y la suma de las tablas
del silencio tiene que comprobarse en f32. **Pruebas:** las de `pruebas_f32` con el mismo límite
(−130 dBFS). Hoy el peor caso es −135.5 dBFS, así que el margen es de 5 dB: si no cabe, se descarta.

## 5. Análisis de ReplayGain en ligero + f32

`replaygain::analizar` abre con `decodificador::abrir`, en modo normal. Con `abrir_con` y los dos
ajustes, la conversión baja de 86 a 42 ms por cada 4 s de DSD128, y el análisis completo un 38 %. La
sonoridad cambia 0.005 LUFS y el pico real 0.0001.

**Cuidados:** el pico real se mide en la señal a 176.4 kHz, con algo menos de ultrasonido. No hace
falta repetir los análisis guardados. **Prueba:** los dos modos dan la misma sonoridad (±0.05 LUFS) y
el mismo pico (±0.05 dB) en DSD64, 128 y 256.

## Orden propuesto

1 y 5 primero: ganancia medida y poco riesgo. 3a con una medición de batería. 2 y 4 solo si un teléfono
modesto lo pide.

---

# Parte 3 · Qué medir para decidir

En un teléfono modesto, no solo en el LG G8. El mismo APK, la misma canción, sin otras pistas en medio,
30 s o más y la pantalla apagada:

1. DSD64, DSD128 y DSD256, en los cuatro modos (ninguno, ligero, f32, los dos).
2. De cada uno, el informe de «Diagnóstico de reproducción». En la sección `dsd`:
   - `factor_tiempo_real_min`: el margen en el peor momento. Es la cifra que manda.
   - `subdesbordamientos_motor` y `subdesbordamientos_backend`: tienen que ser 0.
   - `modo` y `precision`: que sean los que se quería medir.
3. Aparte, el remuestreo no está en la sección `dsd`. Convendría agregar ahí su factor
   (`metricas.remuestreo.factor_tiempo_real`), porque es donde más ahorra «DSD ligero».

| Resultado en el teléfono modesto | Qué hacer |
|---|---|
| DSD256 normal con mínimo ≥ 3× y sin cortes | Forma A o nada; de la Parte 2, solo 1 y 5 |
| DSD256 bajo 3×, pero bien con los dos ajustes | Forma B, y 1 y 5 |
| DSD256 con cortes aun con los dos ajustes | Todo lo anterior, y medir 2, 3b y 4 |

## Detalles menores pendientes

- En un archivo incompleto, buscar más allá del corte hace que el aviso diga que faltó menos de lo real.
- Si el almacenamiento se pierde a media canción, un DSD termina como `ARCHIVO_INCOMPLETO` y no como
  `ERROR_LECTURA`.
