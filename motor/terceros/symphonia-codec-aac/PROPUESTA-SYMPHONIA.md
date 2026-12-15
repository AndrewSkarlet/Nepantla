# Propuesta para Symphonia (borrador, NO enviado)

Descripción del cambio de `LEEME-NEPANTLA.md`, en inglés, lista para abrir un issue o un pull
request en <https://github.com/pdeljanov/Symphonia> si se decide proponerlo. No se ha enviado.
Antes de enviarla: revisar que el problema siga en la versión vigente y si ya hay un issue abierto
sobre SBR/HE-AAC.

---

## aac: return `Unsupported` when SBR data is found in the bitstream (implicit HE-AAC)

### Problem

The AAC decoder only supports AAC-LC. When HE-AAC is signalled **explicitly** (AOT 5/29, or SBR in
the AudioSpecificConfig), `AacDecoder::try_new` already returns `Unsupported("aac: aac too complex")`.

With **implicit** signalling, however, the stream declares AAC-LC and carries SBR (and, for HE-AACv2,
PS) only as `EXT_SBR_DATA` / `EXT_SBR_DATA_CRC` extension payloads inside fill elements. This is common
in ADTS streams and in many MP4 files. In that case the decoder sets `sbr_present` and keeps decoding
the core:

```rust
// EXT_SBR_DATA (0xd)
// EXT_SBR_DATA_CRC (0xe)
0xd | 0xe => self.asc.sbr_present = true,
```

The result is audio that decodes without errors but is wrong: half the intended sample rate, no high
band, and for HE-AACv2 mono instead of stereo. Applications have no way to tell, other than
comparing against the container's sample rate.

### Proposed change

Treat implicit SBR the same as explicit SBR and return an `Unsupported` error as soon as SBR data is
seen:

```diff
                             // EXT_SBR_DATA (0xd)
                             // EXT_SBR_DATA_CRC (0xe)
-                            0xd | 0xe => self.asc.sbr_present = true,
+                            0xd | 0xe => {
+                                self.asc.sbr_present = true;
+                                return unsupported_error("aac: SBR (HE-AAC)");
+                            }
```

Since SBR data appears in the first frames of an HE-AAC stream, applications can detect it right after
opening the track by decoding a few packets, then reset the decoder and seek back to the start.

### Alternatives

If silently falling back to the AAC-LC core is considered useful for some users, an alternative is to
keep the current behaviour by default and make it visible instead, for example through a decoder
option (`reject_sbr: bool`) or by exposing a flag that SBR/PS was found, so applications can decide.
Either is fine for us; the main request is that implicit HE-AAC is not decoded at reduced quality
without any signal.

### Testing

- An ADTS stream that declares AAC-LC 22.05 kHz stereo with SBR fill elements (ffprobe reports it as
  HE-AAC 44.1 kHz) now fails on the first packet with `Unsupported("aac: SBR (HE-AAC)")`.
- Plain AAC-LC files (ADTS and MP4, 44.1 kHz and 22.05 kHz) decode exactly as before.

We can provide the small test file (generated, silent content, no third-party audio) if useful.
