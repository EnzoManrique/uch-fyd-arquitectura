# Pruebas del Asistente IA (Etapa 4): todo pasa exclusivamente por el Gateway http://localhost:8088
$g = 'http://localhost:8088'

function Post($url, $cuerpo, $headers) {
    $f = New-TemporaryFile; [IO.File]::WriteAllText($f, $cuerpo)
    $a = @('-s', '-i', '-X', 'POST', $url, '-H', 'Content-Type: application/json')
    foreach ($h in $headers) { $a += @('-H', $h) }
    $r = (& curl.exe @a --data-binary "@$f") -join "`n"
    Remove-Item $f
    return $r
}
function Cuerpo($r) { ($r -split "`r?`n`r?`n", 2)[1] }

Write-Host "== 1. Catalogo paginado"
$p = curl.exe -s "$g/v1/articulos?size=20&page=0" | ConvertFrom-Json
$p | Format-List | Out-String | Write-Host

Write-Host "== 2. Sin token -> 401"
(Post "$g/v1/asistente/recomendar" '{"consulta":"canos pvc"}' @()) -split "`n" | Select-Object -First 1

$r = Post "$g/v1/auth/login" '{"email":"admin@uchfyd.com","password":"Admin123!"}' @()
$auth = "Authorization: Bearer $((Cuerpo $r | ConvertFrom-Json).accessToken)"

Write-Host "== 3. Recomendacion"
$r = Post "$g/v1/asistente/recomendar" '{"consulta":"Necesito 4 canos de PVC de 110mm, 4 codos de 110 y adhesivo para PVC","presupuestoMaximo":120000}' @($auth)
($r -split "`n" | Select-Object -First 1); Cuerpo $r

Write-Host "== 4. Presupuesto muy chico"
$r = Post "$g/v1/asistente/recomendar" '{"consulta":"surtidor de agua y llave de paso","presupuestoMaximo":9000}' @($auth)
Cuerpo $r

Write-Host "== 5. Validacion (consulta corta) -> 400"
$r = Post "$g/v1/asistente/recomendar" '{"consulta":"x"}' @($auth)
($r -split "`n" | Select-Object -First 1); Cuerpo $r
