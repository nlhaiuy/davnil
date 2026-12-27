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
  me.saket.telephoto:zoomable-image-coil3 dev.jdtech.mpv:libmpv org.apache.commons:commons-compress org.tukaani:xz; do show $c $d; done
echo "gradle $(curl -fsS https://services.gradle.org/versions/current | grep -o '"version" *: *"[^"]*"')"
