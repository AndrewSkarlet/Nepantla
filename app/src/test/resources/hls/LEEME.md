# Emisiones HLS de prueba

Un tono de 440 Hz generado, en AAC a 48 kbps, partido de tres formas con ffmpeg como programa aparte. `tono.aac` y `tono.mp3` son los originales: lo que saque `FlujoHls` tiene que ser idéntico.

```sh
ffmpeg -f lavfi -i "sine=440:d=3:r=44100" -ac 2 -c:a aac -b:a 48k -f adts tono.aac
ffmpeg -i tono.aac -c copy -f hls -hls_time 1 -hls_list_size 0 -hls_segment_filename 'ts%d.ts' ts.m3u8
ffmpeg -i tono.aac -c copy -bsf:a aac_adtstoasc -f hls -hls_segment_type fmp4 -hls_time 1 -hls_list_size 0 -hls_fmp4_init_filename inicio.mp4 -hls_segment_filename 'f%d.m4s' mp4.m3u8
ffmpeg -i tono.aac -c copy -f hls -hls_time 1 -hls_list_size 0 -hls_key_info_file llave.txt -hls_segment_filename 'c%d.ts' cifrada.m3u8   # llave.bin: 0123456789abcdef
ffmpeg -f lavfi -i "sine=440:d=2:r=44100" -ac 2 -b:a 48k -write_xing 0 -id3v2_version 0 -f mp3 tono.mp3
ffmpeg -i tono.mp3 -c copy -f mpegts mp3.ts
```
