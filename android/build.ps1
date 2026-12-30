# Builds Smart-Mouse.apk, and with -StoreId com.yourname.smartmouse also store/Smart-Mouse.aab for Google Play.
# The store id is permanent after the first upload, so choose it with care.
# Needs the tools in %USERPROFILE%\tools\android (jdk, platform, build-tools).
param([ValidatePattern('^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$')][string]$StoreId)
$ErrorActionPreference = 'Stop'
$t = "$env:USERPROFILE\tools\android"
$jdk = (Get-ChildItem "$t\jdk" -Directory)[0].FullName
$bt = "$t\build-tools\android-15"; $jar = "$t\platform\android-35\android.jar"
$env:JAVA_HOME = $jdk
$out = Join-Path ([IO.Path]::GetTempPath()) "phonepen-build-$PID"
function Invoke-Tool { $exe, $rest = $args; & $exe @rest; if ($LASTEXITCODE) { throw "failed: $exe (see the messages above)" } }
New-Item -ItemType Directory -Force "$out\classes", "$out\dex" | Out-Null
Push-Location $PSScriptRoot
try {
    Invoke-Tool "$bt\aapt2.exe" compile --dir res -o "$out\res.zip"
    Invoke-Tool "$bt\aapt2.exe" link -I $jar --manifest AndroidManifest.xml -o "$out\base.apk" "$out\res.zip"
    $src = Get-ChildItem src -Recurse -Filter *.java | ForEach-Object { Resolve-Path $_.FullName -Relative }
    Invoke-Tool "$jdk\bin\javac.exe" -encoding UTF-8 -source 11 -target 11 '-Xlint:all,-deprecation,-options,-serial,-classfile' -classpath $jar -d "$out\classes" @src
    $cls = Get-ChildItem "$out\classes" -Recurse -Filter *.class | ForEach-Object FullName
    Invoke-Tool "$jdk\bin\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --release --min-api 28 --lib $jar --output "$out\dex" @cls
    Invoke-Tool "$jdk\bin\jar.exe" uf "$out\base.apk" -C "$out\dex" classes.dex
    Invoke-Tool "$bt\zipalign.exe" -f 4 "$out\base.apk" "$out\aligned.apk"
    # The signing key stays on this computer. Keep it: Android accepts updates only with the same key.
    $ks = "$t\phonepen-signing.p12"; $pw = "$t\phonepen-signing.txt"
    if (-not (Test-Path $ks)) {
        [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24)) | Set-Content -NoNewline $pw
        Invoke-Tool "$jdk\bin\keytool.exe" -genkeypair -keystore $ks -storetype PKCS12 '-storepass:file' $pw -alias phonepen -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Smart-Mouse'
    }
    Invoke-Tool "$jdk\bin\java.exe" -jar "$bt\lib\apksigner.jar" sign --ks $ks --ks-pass "file:$pw" --out "$PSScriptRoot\..\Smart-Mouse.apk" "$out\aligned.apk"
    Remove-Item "$PSScriptRoot\..\Smart-Mouse.apk.idsig" -ErrorAction SilentlyContinue
    Get-Item "$PSScriptRoot\..\Smart-Mouse.apk" | Select-Object Name, Length
    if ($StoreId) {                                     # an app bundle: the same parts in the folders and format Google Play wants
        $aab = "$PSScriptRoot\..\store\Smart-Mouse.aab"; $b = "$out\bundle"
        New-Item -ItemType Directory -Force "$b\base\manifest", "$b\base\dex", "$PSScriptRoot\..\store" | Out-Null
        Invoke-Tool "$bt\aapt2.exe" link --proto-format -I $jar --manifest AndroidManifest.xml --rename-manifest-package $StoreId -o "$out\proto.zip" "$out\res.zip"
        Expand-Archive "$out\proto.zip" "$b\base"
        Move-Item "$b\base\AndroidManifest.xml" "$b\base\manifest"
        Copy-Item "$out\dex\classes.dex" "$b\base\dex"
        $v = [Text.Encoding]::ASCII.GetBytes('1.18.1')      # BundleConfig { bundletool { version } }
        [IO.File]::WriteAllBytes("$b\BundleConfig.pb", [byte[]](@(0x0A, ($v.Length + 2), 0x12, $v.Length) + $v))
        Remove-Item $aab -ErrorAction SilentlyContinue
        Invoke-Tool "$jdk\bin\jar.exe" --create --no-manifest --file $aab -C $b .
        Invoke-Tool "$jdk\bin\jarsigner.exe" -keystore $ks -storetype PKCS12 '-storepass:file' $pw -sigalg SHA256withRSA -digestalg SHA-256 $aab phonepen
        Get-Item $aab | Select-Object Name, Length
    }
} finally { Pop-Location; Remove-Item -Recurse -Force $out }
