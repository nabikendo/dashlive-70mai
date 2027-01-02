#!/bin/bash
# video.sh <saida.h264>: 12 s de vídeo no formato da A200 (640×360, 30 qps, sem quadros B), com um ônibus e pessoas que
# se aproximam e se afastam. A foto vem de um pacote público do PyPI e não fica no repositório.
set -e
T=$(mktemp -d)
pip download -q --no-deps -d "$T" ultralytics==8.3.40
unzip -qo "$T"/ultralytics-*.whl ultralytics/assets/bus.jpg -d "$T"
ffmpeg -v error -y -loop 1 -framerate 30 -t 12 -i "$T/ultralytics/assets/bus.jpg" \
  -vf "scale=960:1280,pad=2276:1280:(ow-iw)/2:0:color=0x707478,zoompan=z='1+0.9*(1-cos(2*PI*on/360))/2':x='iw/2-iw/zoom/2':y='ih/2-ih/zoom/2':d=1:s=640x360:fps=30,format=yuv420p" \
  -c:v libx264 -profile:v high -level 5.1 -bf 0 -refs 1 -g 30 -b:v 2M -x264-params slices=1:repeat-headers=1 -f h264 "$1"
rm -rf "$T"
