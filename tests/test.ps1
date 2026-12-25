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
