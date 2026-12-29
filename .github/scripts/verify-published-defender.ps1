$ErrorActionPreference = 'Stop'
if ($env:GITHUB_ACTIONS -ne 'true' -or $env:RUNNER_ENVIRONMENT -ne 'github-hosted') { throw 'Disposable GitHub-hosted runner only' }
$root = Join-Path $env:RUNNER_TEMP 'bag-published-defender-fixture'
New-Item -ItemType Directory -Path $root -ErrorAction Stop | Out-Null
$assets = @(
  @{ Name='BAG-Setup-0.6.0.exe'; Size=126849348; Hash='cf16674f7ce80e66526804bf2c25ba9c8d7b5243ce36661090572344d6f962ef' },
  @{ Name='BAG-Portable-0.6.0.exe'; Size=115592059; Hash='0ba435fbe7a49c09bc98c499e8ca4ab11e47468b3cb849101a33a91edaa2bcde' }
)
$release = Invoke-RestMethod -Uri 'https://api.github.com/repos/borizzzru-dot/BAG/releases/tags/win-v0.6.0' -Headers @{'User-Agent'='BAG-release-verification'}
$active = $false
$status = $null
$started = Get-Date
try {
  $status = Get-MpComputerStatus -ErrorAction Stop
  $status | Select-Object AMRunningMode,AMServiceEnabled,AntivirusEnabled,RealTimeProtectionEnabled,AntivirusSignatureVersion,AntivirusSignatureLastUpdated,AMEngineVersion | ConvertTo-Json -Compress
  $active = $status.AMRunningMode -eq 'Normal' -and $status.AMServiceEnabled -and $status.AntivirusEnabled -and $status.RealTimeProtectionEnabled
} catch { Write-Host 'Microsoft Defender status unavailable:' $_.Exception.Message }
foreach ($cfg in $assets) {
  $asset = $release.assets | Where-Object name -eq $cfg.Name
  $url = 'https://github.com/borizzzru-dot/BAG/releases/download/win-v0.6.0/'+$cfg.Name
  if ($asset.digest -ne ('sha256:'+$cfg.Hash) -or $asset.size -ne $cfg.Size -or $asset.browser_download_url -ne $url) { throw 'Release metadata mismatch' }
  $file = Join-Path $root $cfg.Name
  Invoke-WebRequest -Uri $url -OutFile $file
  if ((Get-Item -LiteralPath $file).Length -ne $cfg.Size -or (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash.ToLowerInvariant() -ne $cfg.Hash) { throw 'Published asset bytes mismatch' }
  Write-Host "$($cfg.Name) SHA256 verified: $($cfg.Hash)"
  $sig = Get-AuthenticodeSignature -LiteralPath $file
  [pscustomobject]@{File=$cfg.Name;Status=$sig.Status.ToString();StatusMessage=$sig.StatusMessage;Signer=$(if ($sig.SignerCertificate) {$sig.SignerCertificate.Subject});Thumbprint=$(if ($sig.SignerCertificate) {$sig.SignerCertificate.Thumbprint})} | ConvertTo-Json -Compress
}
if (!$active) {
  Write-Host 'DEFENDER_SCAN_UNAVAILABLE: Defender is not confirmed enabled with active real-time antivirus. No policy or exclusions changed. No clean verdict.'
  exit 0
}
try {
  Update-MpSignature -ErrorAction Stop
  $status = Get-MpComputerStatus -ErrorAction Stop
  $status | Select-Object AMRunningMode,AMServiceEnabled,AntivirusEnabled,RealTimeProtectionEnabled,AntivirusSignatureVersion,AntivirusSignatureLastUpdated,AMEngineVersion | ConvertTo-Json -Compress
  if (!$status.AMServiceEnabled -or !$status.AntivirusEnabled -or !$status.RealTimeProtectionEnabled -or $status.AMRunningMode -ne 'Normal' -or $null -eq $status.AntivirusSignatureLastUpdated -or ((Get-Date)-$status.AntivirusSignatureLastUpdated).TotalHours -gt 48) {
    Write-Host 'DEFENDER_SCAN_UNAVAILABLE: current active signatures not verified. No clean verdict.'
    exit 0
  }
} catch { Write-Host 'DEFENDER_SCAN_UNAVAILABLE: signature update/status failed:' $_.Exception.Message; exit 0 }
function Check-MatchingThreats {
  $matches = @(Get-MpThreatDetection -ErrorAction Stop | Where-Object { @($_.Resources) | Where-Object { $_ -like "*$root*" } })
  if ($matches.Count -gt 0) {
    $matches | Select-Object ThreatID,InitialDetectionTime,ActionSuccess,Resources | ConvertTo-Json -Compress
    $ids = @($matches | ForEach-Object ThreatID); Get-MpThreat | Where-Object ThreatID -in $ids | Select-Object ThreatID,ThreatName,SeverityID,IsActive | ConvertTo-Json -Compress
    throw 'BAG-associated Microsoft Defender malware/PUA detection; no execution or restoration attempted'
  }
}
function Scan-Path([string]$path) {
  Check-MatchingThreats
  if (!(Test-Path -LiteralPath $path)) { throw 'Artifact unavailable before scanning; do not restore' }
  $before = Get-Date
  Start-MpScan -ScanType CustomScan -ScanPath $path -ErrorAction Stop
  # Event 1000/1001 shows a completed native scan. The cmdlet alone is not a clean result.
  $done = $null
  for ($i=0;$i -lt 120;$i++) {
    Check-MatchingThreats
    $events = @(Get-WinEvent -FilterHashtable @{LogName='Microsoft-Windows-Windows Defender/Operational';ID=1000,1001,1002;StartTime=$before.AddSeconds(-1)} -ErrorAction SilentlyContinue)
    $begin = @($events | Where-Object Id -eq 1000 | Where-Object Message -like "*$path*")
    if ($begin.Count) {
      $ids = @($begin | ForEach-Object { ([xml]$_.ToXml()).Event.EventData.Data | Where-Object Name -eq 'Scan ID' | ForEach-Object '#text' })
      $done = @($events | Where-Object Id -eq 1001 | Where-Object { $vals = @(([xml]$_.ToXml()).Event.EventData.Data | Where-Object Name -eq 'Scan ID' | ForEach-Object '#text'); @($vals | Where-Object { $_ -in $ids }).Count -gt 0 })
      if ($done.Count) { break }
    }
    Start-Sleep -Seconds 2
  }
  Check-MatchingThreats
  if (!(Test-Path -LiteralPath $path) -or !$done.Count) { throw 'Native scan completion/file existence not confirmed; no clean verdict' }
  Write-Host "Native Defender custom scan completed; no matching detection for $path"
}
foreach ($cfg in $assets) { Scan-Path (Join-Path $root $cfg.Name) }
# Only execute the published installer if both native scans finished without detection.
$setup=Join-Path $root 'BAG-Setup-0.6.0.exe'
$install=Join-Path $root 'installed'
$p=Start-Process -FilePath $setup -ArgumentList @('/S',('/D='+$install)) -PassThru
if (!$p.WaitForExit(180000)) { throw 'Installer did not exit; no clean verdict' }
if ($p.ExitCode -ne 0) { throw 'Installer failed, no clean verdict' }
$exe=Join-Path $install 'BAG.exe'
if (!(Test-Path -LiteralPath $exe)) { throw 'Installed executable missing' }
$sig=Get-AuthenticodeSignature -LiteralPath $exe
[pscustomobject]@{File='installed/BAG.exe';SHA256=(Get-FileHash -LiteralPath $exe -Algorithm SHA256).Hash;Status=$sig.Status.ToString();StatusMessage=$sig.StatusMessage;Signer=$(if ($sig.SignerCertificate) {$sig.SignerCertificate.Subject})} | ConvertTo-Json -Compress
Scan-Path $install
Write-Host 'DEFENDER_SCAN_COMPLETED: all scan completion events confirmed, no matching detection on this runner and signature version. This is not a guarantee of SmartScreen reputation or every antivirus.'
