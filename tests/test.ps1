$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath "$PSScriptRoot\.."
New-Item -ItemType Directory -Force -Path build/test | Out-Null
$sources = 'Channels','ChannelMenu','ChannelPad','LiveEdge','LivePace','TapCadence','WebFallback','NetworkRecovery','WebRecovery' |
    ForEach-Object { "app/src/cn/jiankan/livetv/$_.java" }
$checks = 'LivePaceTest','LivePaceRecoveryTest','LivePaceJitterTest','TapCadenceTest','ChannelTest','ChannelPadTest','LiveEdgeTest','WebFallbackTest','NetworkRecoveryTest','WebRecoveryTest'
$testFiles = $checks | ForEach-Object { "tests/$_.java" }
& javac.exe -encoding UTF-8 --release 8 -d build/test @sources @testFiles
if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed' }
foreach ($check in $checks) {
    & java.exe -classpath build/test "cn.jiankan.livetv.$check"
    if ($LASTEXITCODE -ne 0) { throw "$check failed" }
}
if (Test-Path -LiteralPath '.tools/android-35/android.jar') {
    & javac.exe -encoding UTF-8 --release 8 -classpath .tools/android-35/android.jar -d build/test app/src/cn/jiankan/livetv/TvPage.java tests/TvPageTest.java
    if ($LASTEXITCODE -ne 0) { throw 'TV page test compilation failed' }
    & java.exe -classpath 'build/test;.tools/android-35/android.jar' cn.jiankan.livetv.TvPageTest
    if ($LASTEXITCODE -ne 0) { throw 'TV page tests failed' }
}
if (Test-Path -LiteralPath '.tools/media3/media3-exoplayer-1.5.1.jar') {
    # Test doubles shadow only Android services and the HTTP transport.
    # Keep them out of the app and the other test classes.
    $media = '.tools/media3/*;.tools/android-35/android.jar'
    $fixtures = Get-ChildItem -Path tests/media/*.java | ForEach-Object { $_.FullName }
    $players = 'OpeningPlaylist','LivePace','GuardedSpeed' | ForEach-Object { "app/src/cn/jiankan/livetv/$_.java" }
    & javac.exe -encoding UTF-8 --release 8 -classpath $media -d build/test-media @players @fixtures
    if ($LASTEXITCODE -ne 0) { throw 'Media3 fixture compilation failed' }
    & java.exe -classpath "build/test-media;$media" cn.jiankan.livetv.OpeningPlaylistTest
    if ($LASTEXITCODE -ne 0) { throw 'Manifest loading checks failed' }
    & java.exe -classpath "build/test-media;$media" cn.jiankan.livetv.SpeedControlTest
    if ($LASTEXITCODE -ne 0) { throw 'Playback speed checks failed' }
    & java.exe -classpath "build/test-media;$media" cn.jiankan.livetv.SpeedControlTest --variable
    if ($LASTEXITCODE -ne 0) { throw 'Variable download speed checks failed' }
    & java.exe -classpath "build/test-media;$media" cn.jiankan.livetv.SpeedControlTest --recovery
    if ($LASTEXITCODE -ne 0) { throw 'Post-outage latency checks failed' }
    & java.exe -classpath "build/test-media;$media" cn.jiankan.livetv.SpeedControlTest --recovery --independent
    if ($LASTEXITCODE -ne 0) { throw 'Independent post-outage latency checks failed' }
}
