$jdk = "C:\Program Files\Eclipse Adoptium\jdk-8.0.514.1-hotspot\bin"
Set-Location $PSScriptRoot
& "$jdk\javac.exe" -encoding UTF-8 -cp X:\DeerSMP\server.jar DeerUtils.java
if ($LASTEXITCODE -eq 0) { & "$jdk\jar.exe" cf X:\OCHSMP\DeerUtils.jar *.class plugin.yml }
