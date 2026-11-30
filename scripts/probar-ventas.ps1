# Pruebas manuales del Servicio de Ventas (Etapa 2) contra http://localhost:8081
# Requiere que Identidad (3001) y Ventas (8081) estén levantados.
$ErrorActionPreference = 'Continue'
$v = 'http://localhost:8081'
$id = 'http://localhost:3001'

function Llamar($metodo, $url, $cuerpo, $headers) {
    $args2 = @('-s', '-i', '-X', $metodo, $url, '-H', 'Content-Type: application/json')
    foreach ($h in $headers) { $args2 += @('-H', $h) }
    if ($cuerpo) { $f = New-TemporaryFile; [IO.File]::WriteAllText($f, $cuerpo); $args2 += @('--data-binary', "@$f") }
    $out = & curl.exe @args2
    return ($out -join "`n")
}
function Estado($resp) { ($resp -split "`n")[0].Trim() }
function Cuerpo($resp) { ($resp -split "`r?`n`r?`n", 2)[1] }

# --- Tokens: admin (seed) y cliente (registrar + activar) ---
$admin = (Cuerpo (Llamar POST "$id/v1/auth/login" '{"email":"admin@uchfyd.com","password":"Admin123!"}' @())) | ConvertFrom-Json
$tokAdmin = $admin.accessToken
$email = "cliente$(Get-Random)@test.com"
Llamar POST "$id/v1/auth/registro" "{`"nombre`":`"Cliente Prueba`",`"email`":`"$email`",`"password`":`"Cliente123!`"}" @() | Out-Null
$inactivos = (Cuerpo (Llamar GET "$id/v1/usuarios?estado=inactivo" $null @("Authorization: Bearer $tokAdmin"))) | ConvertFrom-Json
$lista = @($inactivos)
$uid = $null; foreach ($u in $lista) { if ($u.email -eq $email) { $uid = $u.id } }
Llamar PATCH "$id/v1/usuarios/$uid" '{"estado":"activo"}' @("Authorization: Bearer $tokAdmin") | Out-Null
$tokCli = ((Cuerpo (Llamar POST "$id/v1/auth/login" "{`"email`":`"$email`",`"password`":`"Cliente123!`"}" @())) | ConvertFrom-Json).accessToken
$A = "Authorization: Bearer $tokCli"

Write-Host "`n=== 1. CATALOGO CACHEADO (ver logs MISS luego HIT) ===" -ForegroundColor Cyan
Estado (Llamar GET "$v/v1/articulos?size=5" $null @())
Estado (Llamar GET "$v/v1/articulos?size=5" $null @())
Write-Host "Logs:"; docker logs uch-fyd-ventas 2>&1 | Select-String 'Catálogo (consultado|servido)' | Select-Object -Last 2 | ForEach-Object { ($_ -replace '.*"message":"([^"]*)".*', '$1') }

Write-Host "`n=== 2. RECHAZO SIN TOKEN / SIN ROL ===" -ForegroundColor Cyan
Write-Host -NoNewline "POST /v1/pedidos sin token -> "; Estado (Llamar POST "$v/v1/pedidos" '{"items":[{"codigoArticulo":"PVC-110-4M","cantidad":1}]}' @("Idempotency-Key: x1"))
Write-Host -NoNewline "POST /v1/articulos como cliente -> "; Estado (Llamar POST "$v/v1/articulos" '{"codigo":"TEST-1","nombre":"Test","categoria":"Test","precioUnitario":10,"stock":1}' @($A))
Write-Host -NoNewline "POST /v1/articulos como admin -> "; Estado (Llamar POST "$v/v1/articulos" "{`"codigo`":`"TEST-$(Get-Random)`",`"nombre`":`"Test`",`"categoria`":`"Test`",`"precioUnitario`":10,`"stock`":1}" @("Authorization: Bearer $tokAdmin"))
Write-Host "Cuerpo del 401:"; Cuerpo (Llamar GET "$v/v1/pedidos" $null @())

Write-Host "`n=== 3. IDEMPOTENCIA ===" -ForegroundColor Cyan
$key = [guid]::NewGuid().ToString()
$body = '{"items":[{"codigoArticulo":"PVC-110-4M","cantidad":2}]}'
$r1 = Llamar POST "$v/v1/pedidos" $body @($A, "Idempotency-Key: $key")
$r2 = Llamar POST "$v/v1/pedidos" $body @($A, "Idempotency-Key: $key")
$r3 = Llamar POST "$v/v1/pedidos" '{"items":[{"codigoArticulo":"PVC-110-4M","cantidad":3}]}' @($A, "Idempotency-Key: $key")
Write-Host "1er envio: $(Estado $r1)  numero: $(((Cuerpo $r1) | ConvertFrom-Json).numero)"
Write-Host "reintento : $(Estado $r2)  numero: $(((Cuerpo $r2) | ConvertFrom-Json).numero)"
Write-Host "misma key, otro cuerpo: $(Estado $r3)"
Write-Host -NoNewline "sin Idempotency-Key: "; Estado (Llamar POST "$v/v1/pedidos" $body @($A))

Write-Host "`n=== 4. CONCURRENCIA: 15 pedidos simultaneos de 1 unidad sobre PVC-40-3M (stock=5) ===" -ForegroundColor Cyan
$bf = Join-Path $env:TEMP "pedido-conc.json"; [IO.File]::WriteAllText($bf, '{"items":[{"codigoArticulo":"PVC-40-3M","cantidad":1}]}')
$jobs = 1..15 | ForEach-Object {
    Start-Job -ArgumentList $v, $tokCli, $bf -ScriptBlock {
        param($v, $t, $bf)
        $k = [guid]::NewGuid().ToString()
        curl.exe -s -o NUL -w "%{http_code}" -X POST "$v/v1/pedidos" -H "Content-Type: application/json" -H "Authorization: Bearer $t" -H "Idempotency-Key: $k" --data-binary "@$bf"
    }
}
$codigos = $jobs | Wait-Job | Receive-Job
$jobs | Remove-Job
$codigos | Group-Object | ForEach-Object { Write-Host "HTTP $($_.Name): $($_.Count)" }
$art = (Cuerpo (Llamar GET "$v/v1/articulos/PVC-40-3M" $null @())) | ConvertFrom-Json
Write-Host "Stock final PVC-40-3M = $($art.stock) (nunca negativo => 0% sobreventa)"
