param([Parameter(Mandatory=$true)][ValidateSet('A','B')][string]$Variant,
      [Parameter(Mandatory=$true)][ValidateSet('2','3')][string]$Factor)
$ErrorActionPreference='Stop'
if($env:LOCAL_TEST_CONFIRMED -ne 'true'){throw 'Banc local non confirmé'}
$project="candronex-qualite-slow-$($Variant.ToLower())-$Factor"
$root=(Get-Location).Path
$out=Join-Path $root "target/slow-local/$Variant-x$Factor"
if(Test-Path $out){
    # Retry only an attempt that never reached k6 (e.g. network allocation failure).
    if(Get-ChildItem (Split-Path $out) -Directory | Where-Object {$_.Name -like "$Variant-x$Factor*" -and (Test-Path (Join-Path $_.FullName 'k6.log'))}){
        throw 'Sonde déjà commencée : ne pas réutiliser les données existantes'
    }
    $out = "$out-retry-$(Get-Date -Format yyyyMMddHHmmss)"
}
[IO.Directory]::CreateDirectory($out) | Out-Null
$compose=@('compose','-p',$project,'-f','docker-compose.yml','-f','k6/compose.banc.yml','-f','k6/phase3/compose.local-bench.yml')
$env:CANDRONEX_ACTIVATION_MODE=if($Variant -eq 'A'){'REST'}else{'KAFKA'}
$env:NETWORK_ADAPTER='mock'
$env:RESEAU_CONCURRENCE_MAX='16'
$env:SLICE_KAFKA_CONCURRENCY='16'
$env:SLICE_DB_POOL_SIZE='64'
$env:CANDRONEX_PDU_ENABLED='false'
$env:MOCK_GRAINE='42'
$env:MOCK_TAUX_ECHEC='0'
$env:MOCK_LATENCE_MIN_MS=[string](300*[int]$Factor)
$env:MOCK_LATENCE_MAX_MS=[string](1500*[int]$Factor)
$env:MOCK_DELAI_ATTENTE_MS='5000'
$env:OTEL_ECHANTILLONNAGE='0.01'
$env:BASE_URL='http://127.0.0.1:8088'
$env:KEYCLOAK_URL='http://127.0.0.1:8081'
$env:CLIENT_ID='inspectra-demo'
$env:CLIENT_SECRET=(Get-Content .env | Where-Object {$_ -match '^INSPECTRA_DEMO_SECRET='}).Substring('INSPECTRA_DEMO_SECRET='.Length)
$env:TEST_ENV='true'
$env:VARIANT=$Variant
# Same identities in each fresh project and for both profiles.
$env:RUN_ID='900001'
$env:FLEET_SIZE='10'
$env:POLL_TIMEOUT_S='120'
$env:POLL_INTERVAL_S='1'
$k6=(Get-ChildItem target/k6-local -Filter k6.exe -Recurse | Select-Object -First 1).FullName
try {
    & docker @compose up -d --build api-gateway drone-service fleet-management-service commande-service slice-service jaeger prometheus
    if($LASTEXITCODE){throw 'Démarrage du banc impossible'}
    Start-Sleep -Seconds 30
    & $k6 run --quiet --summary-export (Join-Path $out 'summary.json') k6/phase3/fleet-smoke.js 2>&1 | Tee-Object -FilePath (Join-Path $out 'k6.log')
    $code=$LASTEXITCODE
    $code | Set-Content (Join-Path $out 'exit-code.txt')
    if($code){throw "Sonde incomplète : $code"}
    $line=Get-Content (Join-Path $out 'k6.log') | Where-Object {$_ -match 'P3_RECORD.*kind\\":\\"order'} | Select-Object -First 1
    if(!$line -or $line -notmatch 'orderId\\":\\"([0-9a-f-]{36})'){throw 'Ordre non retrouvé dans les traces'}
    $oid=$Matches[1];$parsed=[Guid]::Parse($oid)
    $q="SELECT count(*),count(*) FILTER (WHERE etat='ACTIF'), round(EXTRACT(EPOCH FROM max(completed_at)-min(accepted_at))::numeric,3) FROM service WHERE commande_id='$parsed';"
    & docker exec "$project-slice-db-1" psql -U slice -d slice -At -c $q | Set-Content (Join-Path $out 'business.txt')
} finally {
    # Remove only the dedicated disposable containers and networks; keep volumes.
    & docker @compose down
}
