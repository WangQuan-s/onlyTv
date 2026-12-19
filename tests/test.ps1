$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath "$PSScriptRoot\.."
New-Item -ItemType Directory -Force -Path build/test | Out-Null
& javac.exe -encoding UTF-8 --release 8 -d build/test app/src/cn/jiankan/livetv/Channels.java app/src/cn/jiankan/livetv/ChannelMenu.java app/src/cn/jiankan/livetv/ChannelPad.java app/src/cn/jiankan/livetv/LiveEdge.java app/src/cn/jiankan/livetv/LivePace.java tests/LivePaceTest.java tests/ChannelTest.java tests/ChannelPadTest.java tests/LiveEdgeTest.java
if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed' }
& java.exe -classpath build/test cn.jiankan.livetv.ChannelTest
if ($LASTEXITCODE -ne 0) { throw 'Navigation tests failed' }
& java.exe -classpath build/test cn.jiankan.livetv.ChannelPadTest
if ($LASTEXITCODE -ne 0) { throw 'Keypad tests failed' }
& java.exe -classpath build/test cn.jiankan.livetv.LiveEdgeTest
if ($LASTEXITCODE -ne 0) { throw 'Live edge tests failed' }
& java.exe -classpath build/test cn.jiankan.livetv.LivePaceTest
if ($LASTEXITCODE -ne 0) { throw 'Live pace tests failed' }
if (Test-Path -LiteralPath '.tools/android-35/android.jar') {
    & javac.exe -encoding UTF-8 --release 8 -classpath .tools/android-35/android.jar -d build/test app/src/cn/jiankan/livetv/TvPage.java tests/TvPageTest.java
    if ($LASTEXITCODE -ne 0) { throw 'TV page test compilation failed' }
    & java.exe -classpath 'build/test;.tools/android-35/android.jar' cn.jiankan.livetv.TvPageTest
    if ($LASTEXITCODE -ne 0) { throw 'TV page tests failed' }
}
