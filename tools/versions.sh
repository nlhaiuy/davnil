#!/bin/bash
# 查各依赖的最新版本：最新稳定版，以及最新的任意版本。
show() {
  repo=$1 group=${2%:*} name=${2#*:}
  list=$(curl -fsS "$repo/${group//.//}/$name/maven-metadata.xml" | grep -o '<version>[^<]*' | cut -c10-)
  stable=$(echo "$list" | grep -vE -- '-(alpha|beta|rc|RC|Beta|M[0-9]|dev|SNAPSHOT)' | sort -V | tail -1)
  latest=$(echo "$list" | grep -vE 'SNAPSHOT|-dev' | sort -V | tail -1)
  echo "$2 stable=$stable latest=$latest"
}
g=https://dl.google.com/android/maven2
c=https://repo1.maven.org/maven2
for d in androidx.compose:compose-bom androidx.compose.material3:material3 androidx.activity:activity-compose \
  androidx.core:core-ktx androidx.lifecycle:lifecycle-viewmodel-compose androidx.navigation3:navigation3-ui \
  androidx.media3:media3-exoplayer com.android.tools.build:gradle androidx.graphics:graphics-shapes; do show $g $d; done
for d in org.jetbrains.kotlin:kotlin-gradle-plugin com.squareup.okhttp3:okhttp io.coil-kt.coil3:coil-compose \
  me.saket.telephoto:zoomable-image-coil3 dev.jdtech.mpv:libmpv org.apache.commons:commons-compress org.tukaani:xz me.zhanghai.android.libarchive:library \
  dev.rikka.shizuku:api dev.rikka.shizuku:provider junit:junit org.json:json; do show $c $d; done
echo "gradle $(curl -fsS https://services.gradle.org/versions/current | grep -o '"version" *: *"[^"]*"')"

# 打印 Material 3 里要用到的接口签名，写界面时对照
dir=$(mktemp -d)
curl -fsS -o "$dir/s.jar" "$g/androidx/compose/material3/material3-android/1.5.0/material3-android-1.5.0-sources.jar"
unzip -q -o "$dir/s.jar" -d "$dir/src"
python3 - "$dir/src" <<'PY'
import os, re, sys
wanted = ["MaterialExpressiveTheme", "SegmentedListItem", "segmentedShapes", "segmentedColors", "ShortNavigationBar", "ShortNavigationBarItem",
          "LargeFlexibleTopAppBar", "MediumFlexibleTopAppBar", "LoadingIndicator", "ContainedLoadingIndicator", "LinearWavyProgressIndicator",
          "FilledIconButton", "FilledTonalIconButton", "FilledIconToggleButton", "ToggleButton", "ButtonGroup", "HorizontalFloatingToolbar",
          "FloatingActionButtonMenu", "ToggleFloatingActionButton", "SliderDefaults"]
for root, _, files in os.walk(sys.argv[1]):
    for name in sorted(files):
        if not name.endswith(".kt"): continue
        lines = open(os.path.join(root, name)).read().split("\n")
        for i, line in enumerate(lines):
            m = re.match(r"\s*(public )?fun (<[^>]+> )?([\w.]+\.)?(\w+)\(", line)
            if not m or m.group(4) not in wanted or "private" in line or "internal" in line: continue
            start = i
            while start and lines[start - 1].lstrip().startswith("@"): start -= 1
            out, depth, j = [l for l in lines[start:i]], 0, i
            while j < len(lines):
                out.append(lines[j]); depth += lines[j].count("(") - lines[j].count(")")
                if depth <= 0: break
                j += 1
            print(f"### {name}"); print("\n".join(out))
PY
