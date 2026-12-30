#!/usr/bin/env bash
# Checks the APKs CI is about to hand out, then writes SHA256SUMS.txt.
#   check_apks.sh DIST VERSION SIGNED
# Fails if an APK is missing, extra files are present, an APK isn't Klipzu VERSION, holds native
# code for a different CPU type than its name says, or (for signed builds) isn't release-signed.
set -euo pipefail
dist=$1 version=$2 signed=$3
bt=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
aapt2="$bt/aapt2"; apksigner="$bt/apksigner"; zipalign="$bt/zipalign"
expected="arm64-v8a armeabi-v7a x86_64"
summary=${GITHUB_STEP_SUMMARY:-/dev/null}

cd "$dist"
extra=$(ls | grep -vE "^klipzu-$version-(arm64-v8a|armeabi-v7a|x86_64)\.apk$" || true)
if [ -n "$extra" ]; then echo "::error::Unexpected files next to the APKs: $extra"; exit 1; fi

{
  echo "### Klipzu $version APKs"
  echo
  echo "| File | For | Size | SHA-256 |"
  echo "| --- | --- | --- | --- |"
} >> "$summary"

rm -f SHA256SUMS.txt
for abi in $expected; do
  f="klipzu-$version-$abi.apk"
  [ -f "$f" ] || { echo "::error::$f was not built"; exit 1; }
  badging=$("$aapt2" dump badging "$f")
  pkg=$(echo "$badging" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
  vname=$(echo "$badging" | sed -n "s/^package: .*versionName='\([^']*\)'.*/\1/p")
  vcode=$(echo "$badging" | sed -n "s/^package: .*versionCode='\([^']*\)'.*/\1/p")
  native=$(echo "$badging" | sed -n "s/^native-code: //p" | tr -d "'")
  [ "$pkg" = "com.klipzu.app" ] || { echo "::error::$f is package '$pkg'"; exit 1; }
  [ "$vname" = "$version" ] || { echo "::error::$f says version '$vname', expected $version"; exit 1; }
  [ "$native" = "$abi" ] || { echo "::error::$f holds native code for '$native', expected only $abi"; exit 1; }

  # Verify manifest has neither android:testOnly nor android:debuggable.
  manifest=$("$aapt2" dump xmltree --file AndroidManifest.xml "$f")
  if echo "$manifest" | grep -q "android:testOnly"; then
    echo "::error::$f has android:testOnly set in AndroidManifest.xml"; exit 1
  fi
  if echo "$manifest" | grep -q "android:debuggable"; then
    echo "::error::$f has android:debuggable set in AndroidManifest.xml"; exit 1
  fi

  # Verify resources.arsc is uncompressed (Stored) for Android 11+ PackageInstaller.
  arsc_line=$(unzip -lv "$f" resources.arsc | grep "resources.arsc" || true)
  if ! echo "$arsc_line" | grep -q "Stored"; then
    echo "::error::$f resources.arsc is not uncompressed (Stored): $arsc_line"; exit 1
  fi

  # Verify 4-byte ZIP alignment required by Android PackageManager.
  "$zipalign" -c -v 4 "$f" >/dev/null || { echo "::error::$f failed zipalign -c -v 4"; exit 1; }

  # Full verbose signature verification.
  certs=$("$apksigner" verify --verbose --print-certs "$f")
  sha=$(sha256sum "$f" | cut -d' ' -f1)
  size=$(stat -c %s "$f")
  echo "$sha  $f" >> SHA256SUMS.txt
  # apksigner prints "Signer #1 certificate DN: …" (older) or "Signer (minSdkVersion=…) certificate DN: …".
  dn=$(echo "$certs" | grep -i "certificate DN:" | head -1 | sed 's/.*certificate DN: //')
  cert=$(echo "$certs" | grep -i "certificate SHA-256 digest:" | head -1 | sed 's/.*digest: //')
  [ -n "$dn" ] && [ -n "$cert" ] || { echo "::error::Couldn't read $f's signer:"; echo "$certs"; exit 1; }
  if [ "$signed" = "true" ]; then
    if echo "$dn" | grep -q "CN=Android Debug"; then
      echo "::error::$f is signed with the debug key"; exit 1
    fi
    echo "$certs" | grep -q "Verified using v2 scheme (APK Signature Scheme v2): true" || { echo "::error::$f missing APK Signature Scheme v2"; echo "$certs"; exit 1; }
    echo "$certs" | grep -q "Verified using v3 scheme (APK Signature Scheme v3): true" || { echo "::error::$f missing APK Signature Scheme v3"; echo "$certs"; exit 1; }
  fi
  echo "$f: $pkg $vname ($vcode), $native, $size bytes, zipalign=OK, resources.arsc=Stored, testOnly=absent, signer $dn, cert SHA-256 $cert"
  case $abi in
    arm64-v8a) for_="Most phones since 2017 (Redmi Note 14 Pro 5G)";;
    armeabi-v7a) for_="Older 32-bit phones";;
    x86_64) for_="Emulators, Chromebooks";;
  esac
  echo "| \`$f\` | $for_ | $((size / 1048576)) MB | \`$sha\` |" >> "$summary"
done
sha256sum -c SHA256SUMS.txt
{
  echo
  echo "Signed with the release key: $signed. Signer certificate SHA-256: \`${cert:-unknown}\`."
  echo "No universal APK: each APK carries Python and ffmpeg for one CPU type, so a universal one would be about three times as large."
} >> "$summary"
cat SHA256SUMS.txt
