#!/bin/bash
# 生成假数据、测试证书，并让本次调试包信任它。生成的内容都不进仓库。
set -euo pipefail
work="$1"
data="$work/data"
mkdir -p "$data/照片" "$data/音乐" "$data/视频/旅行" "$data/一个名字比较长的项目资料文件夹/子目录"

colors=(steelblue darkorange seagreen orchid firebrick goldenrod)
for i in "${!colors[@]}"; do
  size=1600x1200; [ $((i % 3)) -eq 2 ] && size=1200x1600
  ffmpeg -v error -f lavfi -i "color=${colors[$i]}:s=$size" -f lavfi -i "testsrc2=s=600x600" \
    -filter_complex "overlay=(W-w)/2:(H-h)/2" -frames:v 1 "$data/照片/IMG_2026120$((i + 1))_0930.jpg"
done
for name in "晴天的下午" "Night Drive" "一首名字特别特别长的歌曲用来检查换行和省略"; do
  ffmpeg -v error -f lavfi -i "sine=frequency=330:duration=180" -metadata title="$name" -metadata artist="测试歌手" \
    -b:a 64k "$data/音乐/$name.mp3"
done
# 一首带内嵌封面的歌
ffmpeg -v error -i "$data/音乐/Night Drive.mp3" -i "$data/照片/IMG_20261202_0930.jpg" -map 0:a -map 1:v -c copy \
  -id3v2_version 3 -disposition:v attached_pic "$work/art.mp3" && mv "$work/art.mp3" "$data/音乐/Night Drive.mp3"
# 随机播放测试用：歌多一些，碰巧选中的机会才小
mkdir -p "$data/随机测试"
for n in 1 2 3 4 5 6 7 8; do
  ffmpeg -v error -f lavfi -i "sine=frequency=$((200 + n * 50)):duration=120" -b:a 32k "$data/随机测试/曲$n.mp3"
done
printf '[00:00.00]第一句歌词\n[00:10.00]第二句歌词\n[00:20.00]第三句歌词\n' > "$data/音乐/晴天的下午.lrc"
cp "$data/照片/IMG_20261201_0930.jpg" "$data/音乐/cover.jpg"
for n in 1 2; do
  ffmpeg -v error -f lavfi -i "testsrc2=s=1280x720:d=120:r=24" -f lavfi -i "sine=duration=120" \
    -c:v libx264 -preset ultrafast -pix_fmt yuv420p -c:a aac -shortest "$data/视频/旅行/第 $n 集.mp4"
done
printf '1\n00:00:00,000 --> 00:02:00,000\n这是一条外挂字幕\n' > "$data/视频/旅行/第 1 集.srt"
printf '清单\n1. 护照\n2. 充电器\n' > "$data/出行清单.txt"
python3 "$(dirname "$0")/pdf.py" "$data/说明书.pdf"
(cd "$data" && zip -q -r "照片打包.zip" 照片 出行清单.txt 说明书.pdf)
# 超过 1 MB 的文本：分段查看
for i in $(seq 1 40000); do printf '第 %d 行 这是一条很长的日志记录\n' "$i"; done > "$data/运行日志.log"
python3 "$(dirname "$0")/rar.py" "$data/相册.rar" "$data" "照片/IMG_20261201_0930.jpg" "照片/IMG_20261202_0930.jpg" "出行清单.txt"
(cd "$data" && zip -q -j -P 1234 "加密.zip" "照片/IMG_20261201_0930.jpg" "出行清单.txt")
(cd "$data" && 7z a -bso0 -bsp0 -p1234 -mhe=on "加密目录.7z" "出行清单.txt")
head -c 3000000 /dev/urandom > "$data/备份 2026-12.zip"

openssl req -x509 -newkey rsa:2048 -nodes -days 2 -keyout "$work/ca.key" -out "$work/ca.pem" -subj "/CN=davnil test CA" \
  -addext "basicConstraints=critical,CA:TRUE" -addext "keyUsage=critical,keyCertSign"
openssl req -newkey rsa:2048 -nodes -keyout "$work/server.key" -out "$work/server.csr" -subj "/CN=10.0.2.2"
printf 'subjectAltName=IP:10.0.2.2\nbasicConstraints=CA:FALSE\nextendedKeyUsage=serverAuth\n' > "$work/ext"
openssl x509 -req -in "$work/server.csr" -CA "$work/ca.pem" -CAkey "$work/ca.key" -CAcreateserial -days 2 \
  -extfile "$work/ext" -out "$work/server.pem"

overlay=app/src/release
mkdir -p "$overlay/res/raw" "$overlay/res/xml"
cp "$work/ca.pem" "$overlay/res/raw/test_ca.pem"
cat > "$overlay/res/xml/test_network.xml" <<'XML'
<network-security-config>
    <base-config cleartextTrafficPermitted="false">
        <trust-anchors>
            <certificates src="system" />
            <certificates src="@raw/test_ca" />
        </trust-anchors>
    </base-config>
</network-security-config>
XML
mkdir -p "$overlay/res/values"
cat > "$overlay/res/values/update.xml" <<'XML'
<resources>
    <string name="update_api" translatable="false">https://10.0.2.2:8443/update/latest.json</string>
    <string name="update_downloads" translatable="false">https://10.0.2.2:8443/update/</string>
</resources>
XML
cat > "$overlay/AndroidManifest.xml" <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application android:networkSecurityConfig="@xml/test_network" />
</manifest>
XML
