#!/usr/bin/env bash
# Erzeugt kleine Testvideos für den automatischen Emulator-Test (kein echtes Fernsehmaterial).
set -euo pipefail
OUT="${1:-ci-media}"
mkdir -p "$OUT/hls"

ffmpeg -loglevel error -y \
  -f lavfi -i "testsrc2=size=1280x720:rate=25" \
  -f lavfi -i "sine=frequency=440:sample_rate=48000" \
  -t 180 -c:v libx264 -preset ultrafast -profile:v main -pix_fmt yuv420p -g 50 -b:v 1500k \
  -c:a aac -b:a 128k -ac 2 "$OUT/base.mp4"

cat > "$OUT/sub.srt" <<SRT
1
00:00:00,500 --> 00:02:59,000
Nova Player – Untertitel-Test
SRT

# Film mit zwei Tonspuren (deu/eng) und eingebettetem Untertitel
ffmpeg -loglevel error -y -i "$OUT/base.mp4" -i "$OUT/sub.srt" \
  -map 0:v -map 0:a -map 0:a -map 1:0 -c:v copy -c:a copy -c:s mov_text \
  -metadata:s:a:0 language=deu -metadata:s:a:1 language=eng -metadata:s:s:0 language=deu \
  -movflags +faststart "$OUT/movie.mp4"

# "Live"-Sender als MPEG-TS und als HLS
ffmpeg -loglevel error -y -i "$OUT/base.mp4" -c copy -f mpegts "$OUT/live.ts"
ffmpeg -loglevel error -y -i "$OUT/base.mp4" -c copy -f hls -hls_time 4 -hls_playlist_type vod \
  -hls_segment_filename "$OUT/hls/seg%03d.ts" "$OUT/hls/index.m3u8"

ls -la "$OUT"
