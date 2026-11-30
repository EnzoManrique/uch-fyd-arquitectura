# Pruebas manuales del API Gateway (Etapa 3): todo pasa exclusivamente por http://localhost:8088
$ErrorActionPreference = 'Continue'
$g = 'http://localhost:8088'

function Llamar($metodo, $url, $cuerpo, $headers) {
    $args2 = @('-s', '-i', '-X', $metodo, $url, '-H', 'Content-Type: application/json')
    foreach ($h in $headers) { $args2 += @('-H', $h) }
    if ($cuerpo) { $f = New-TemporaryFile; [IO.File]::WriteAllText($f, $cuerpo); $args2 += @('--data-binary', "@$f") }
    return ((& curl.exe @args2) -join "`n")
}
function Linea($resp, $patron) { ($resp -split "`n" | Where-Object { $_ -match $patron } | Select-Object -First 1) }
function Cuerpo($resp) { ($resp -split "`r?`n`r?`n", 2)[1] }

Write-Host "`n== 1. Sin token en ruta protegida -> 401 problem+json"
$r = Llamar GET "$g/v1/pedidos" $null @(); Linea $r '^HTTP'; Linea $r 'Content-Type'; Cuerpo $r

Write-Host "`n== 2. Login (publico)"
$r = Llamar POST "$g/v1/auth/login" '{"email":"admin@uchfyd.com","password":"Admin123!"}' @('X-Request-ID: demo-trazabilidad-001')
Linea $r '^HTTP'; Linea $r 'X-Request-ID'
$tok = (Cuerpo $r | ConvertFrom-Json).accessToken
$auth = "Authorization: Bearer $tok"

Write-Host "`n== 3. Catalogo publico (MISS luego HIT)"
$r = Llamar GET "$g/v1/articulos" $null @(); Linea $r '^HTTP'; Linea $r 'X-Cache'
$r = Llamar GET "$g/v1/articulos" $null @(); Linea $r '^HTTP'; Linea $r 'X-Cache'
$arts = Cuerpo $r | ConvertFrom-Json
$codigo = if ($arts.contenido) { $arts.contenido[0].codigo } elseif ($arts.items) { $arts.items[0].codigo } else { $arts[0].codigo }
Write-Host "Primer articulo: $codigo"

Write-Host "`n== 4. Token falso -> 401"
$r = Llamar GET "$g/v1/pedidos" $null @('Authorization: Bearer abc.def.ghi'); Linea $r '^HTTP'

Write-Host "`n== 5. Pedido con Idempotency-Key (+ reintento) y propagacion de X-Request-ID"
$key = [guid]::NewGuid().ToString()
$body = "{`"items`":[{`"codigoArticulo`":`"$codigo`",`"cantidad`":1}]}"
$r = Llamar POST "$g/v1/pedidos" $body @($auth, "Idempotency-Key: $key", 'X-Request-ID: demo-pedido-001'); Linea $r '^HTTP'; Linea $r 'X-Request-ID'
$r = Llamar POST "$g/v1/pedidos" $body @($auth, "Idempotency-Key: $key"); Linea $r '^HTTP'

Write-Host "`n== 6. Rate limiting en POST /v1/pedidos (esperado 429 + Retry-After)"
1..8 | ForEach-Object {
    $r = Llamar POST "$g/v1/pedidos" $body @($auth, "Idempotency-Key: $([guid]::NewGuid())")
    "{0}: {1} {2}" -f $_, (Linea $r '^HTTP'), (Linea $r 'Retry-After')
}
