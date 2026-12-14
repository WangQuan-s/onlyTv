$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath "$PSScriptRoot\.."
New-Item -ItemType Directory -Force -Path build/test | Out-Null
& javac.exe -encoding UTF-8 --release 8 -d build/test app/src/cn/jiankan/livetv/Channels.java tests/ChannelTest.java
if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed' }
& java.exe -classpath build/test cn.jiankan.livetv.ChannelTest
if ($LASTEXITCODE -ne 0) { throw 'Navigation tests failed' }
