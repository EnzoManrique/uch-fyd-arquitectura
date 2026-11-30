<#
.SYNOPSIS
    Script de demostracion en vivo para la defensa oral — UCH-FyD (Ferreteria Mayorista).
.DESCRIPTION
    Ejecuta 5 bloques de verificacion contra el API Gateway (por defecto http://localhost:8088):
      1. Concurrencia / 0% sobreventa (Bloqueo Optimista @Version + 1 reintento)
      2. Idempotencia en pedidos (Idempotency-Key + SHA-256)
      3. Resiliencia ante caida de servicio-identidad (Circuit Breaker + cache JWKS)
      4. Trazabilidad distribuida de punta a punta (X-Request-ID en logs JSON)
      5. Asistente de Compras con IA (Gemini o Fallback controlado)
    Al finalizar restaura el stock de PVC-40-3M a 20 para garantizar 100% de repetibilidad.
.EXAMPLE
    .\scripts\demo-defensa.ps1
    .\scripts\demo-defensa.ps1 -GatewayUrl http://localhost:8088
#>
param(
    [string]$GatewayUrl = 'http://localhost:8088',
    [string]$AdminEmail = '',
    [string]$AdminPassword = ''
)

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$ArticuloConcurrencia = 'PVC-40-3M'
$StockRestauracion    = 20
$ArticuloGeneral      = 'PVC-110-4M'
$ClienteDemoEmail     = 'cliente.demo@uchfyd.com'
$ClienteDemoPass      = 'Cliente123!'
$ClienteDemoNombre    = 'Ferreteria Demo Defensa S.R.L.'

$resultados = [ordered]@{
    'Bloque 1 - Concurrencia (0% sobreventa)'        = $false
    'Bloque 2 - Idempotencia (Idempotency-Key)'      = $false
    'Bloque 3 - Resiliencia (Circuit Breaker + JWKS)' = $false
    'Bloque 4 - Trazabilidad distribuida (X-Request-ID)' = $false
    'Bloque 5 - Asistente de Compras IA'             = $false
}

# ------------------------------------------------------------------------------
# Funciones auxiliares de presentacion y llamadas HTTP via curl.exe
# ------------------------------------------------------------------------------
function Escribir-Banner($titulo) {
    $linea = '=' * 78
    Write-Host ""
    Write-Host $linea -ForegroundColor Cyan
    Write-Host "  $titulo" -ForegroundColor Cyan
    Write-Host $linea -ForegroundColor Cyan
}

function Escribir-Paso($mensaje) {
    Write-Host "  -> $mensaje" -ForegroundColor Gray
}

function Escribir-Ok($mensaje) {
    Write-Host "  [OK] $mensaje" -ForegroundColor Green
}

function Escribir-Fallo($mensaje) {
    Write-Host "  [FAIL] $mensaje" -ForegroundColor Red
}

function Escribir-Aviso($mensaje) {
    Write-Host "  [INFO] $mensaje" -ForegroundColor Yellow
}

function Invocar-Api {
    param(
        [string]$Metodo,
        [string]$Ruta,
        [object]$Cuerpo = $null,
        [string[]]$Headers = @()
    )

    $url = "$GatewayUrl$Ruta"
    $archivoHeaders = [System.IO.Path]::GetTempFileName()
    $archivoBodyResp = [System.IO.Path]::GetTempFileName()
    $archivoBodyReq = $null

    try {
        $argsCurl = @(
            '-sS',
            '-X', $Metodo,
            '-D', $archivoHeaders,
            '-o', $archivoBodyResp,
            '-w', '%{http_code}',
            '-H', 'Accept: application/json'
        )

        foreach ($h in $Headers) {
            if (-not [string]::IsNullOrWhiteSpace($h)) {
                $argsCurl += @('-H', $h)
            }
        }

        if ($null -ne $Cuerpo) {
            $json = if ($Cuerpo -is [string]) { $Cuerpo } else { ($Cuerpo | ConvertTo-Json -Depth 10 -Compress) }
            $archivoBodyReq = [System.IO.Path]::GetTempFileName()
            [System.IO.File]::WriteAllText($archivoBodyReq, $json, [System.Text.UTF8Encoding]::new($false))
            $argsCurl += @('-H', 'Content-Type: application/json; charset=utf-8', '--data-binary', "@$archivoBodyReq")
        }

        $argsCurl += $url
        $statusStr = (& curl.exe @argsCurl) -join ''
        $statusCode = 0
        [void][int]::TryParse($statusStr.Trim(), [ref]$statusCode)

        $headersCrudos = [System.IO.File]::ReadAllText($archivoHeaders, [System.Text.Encoding]::UTF8)
        $bodyTexto = [System.IO.File]::ReadAllText($archivoBodyResp, [System.Text.Encoding]::UTF8)

        $mapaHeaders = @{}
        foreach ($linea in ($headersCrudos -split "`r?`n")) {
            if ($linea -match '^([^:\s]+)\s*:\s*(.*)$') {
                $mapaHeaders[$Matches[1].ToLowerInvariant()] = $Matches[2].Trim()
            }
        }

        $bodyJson = $null
        if (-not [string]::IsNullOrWhiteSpace($bodyTexto)) {
            try { $bodyJson = $bodyTexto | ConvertFrom-Json } catch { $bodyJson = $null }
        }

        return [pscustomobject]@{
            Status    = $statusCode
            Headers   = $mapaHeaders
            RequestId = $mapaHeaders['x-request-id']
            BodyText  = $bodyTexto
            Json      = $bodyJson
        }
    }
    finally {
        Remove-Item $archivoHeaders, $archivoBodyResp -ErrorAction SilentlyContinue
        if ($archivoBodyReq) { Remove-Item $archivoBodyReq -ErrorAction SilentlyContinue }
    }
}

function Obtener-ArticuloFresco($codigo) {
    # Cache-Control: no-cache salta la cache HTTP del Gateway para leer stock real de Ventas/PostgreSQL
    $resp = Invocar-Api -Metodo 'GET' -Ruta "/v1/articulos/$codigo" -Headers @('Cache-Control: no-cache')
    if ($resp.Status -ne 200) {
        throw "No se pudo consultar el articulo $codigo (HTTP $($resp.Status)): $($resp.BodyText)"
    }
    return $resp.Json
}

function Actualizar-StockArticulo($tokenAdmin, $codigo, [int]$nuevoStock) {
    $actual = Obtener-ArticuloFresco $codigo
    $payload = @{
        codigo         = $actual.codigo
        nombre         = $actual.nombre
        descripcion    = $actual.descripcion
        categoria      = $actual.categoria
        precioUnitario = [decimal]$actual.precioUnitario
        stock          = $nuevoStock
        activo         = [bool]$actual.activo
    }
    $resp = Invocar-Api -Metodo 'PUT' -Ruta "/v1/articulos/$codigo" -Cuerpo $payload -Headers @(
        "Authorization: Bearer $tokenAdmin"
    )
    if ($resp.Status -ne 200) {
        throw "No se pudo actualizar el stock de $codigo a $nuevoStock (HTTP $($resp.Status)): $($resp.BodyText)"
    }
    return $resp.Json
}

function Login-Admin {
    $candidatos = @()
    if ($AdminEmail -and $AdminPassword) {
        $candidatos += @{ email = $AdminEmail; password = $AdminPassword }
    }
    else {
        # Detecta automaticamente si el seed corrio con defaults de docker-compose o con .env
        $candidatos += @{ email = 'admin@uchfyd.com'; password = 'Admin123!' }
        $candidatos += @{ email = 'admin@uch-fyd.local'; password = 'Admin1234!' }
    }

    foreach ($cred in $candidatos) {
        $resp = Invocar-Api -Metodo 'POST' -Ruta '/v1/auth/login' -Cuerpo $cred
        if ($resp.Status -eq 200 -and $resp.Json.accessToken) {
            return [pscustomobject]@{
                Email = $cred.email
                Token = $resp.Json.accessToken
            }
        }
    }
    throw "No se pudo autenticar como admin contra $GatewayUrl/v1/auth/login. Pase -AdminEmail y -AdminPassword."
}

function Asegurar-ClienteActivo($tokenAdmin) {
    # 1. Intentar login directo si el cliente demo ya existe y esta activo
    $login = Invocar-Api -Metodo 'POST' -Ruta '/v1/auth/login' -Cuerpo @{
        email    = $ClienteDemoEmail
        password = $ClienteDemoPass
    }
    if ($login.Status -eq 200 -and $login.Json.accessToken) {
        return $login.Json.accessToken
    }

    # 2. Si no existe, registrarlo (ignorar 409 si ya estaba creado pero inactivo)
    $reg = Invocar-Api -Metodo 'POST' -Ruta '/v1/auth/registro' -Cuerpo @{
        nombre   = $ClienteDemoNombre
        email    = $ClienteDemoEmail
        password = $ClienteDemoPass
    }
    if ($reg.Status -ne 201 -and $reg.Status -ne 409) {
        throw "Error al registrar cliente demo (HTTP $($reg.Status)): $($reg.BodyText)"
    }

    # 3. Buscar el usuario inactivo y activarlo como admin (PATCH /v1/usuarios/{id})
    $listaResp = Invocar-Api -Metodo 'GET' -Ruta '/v1/usuarios?estado=inactivo' -Headers @(
        "Authorization: Bearer $tokenAdmin"
    )
    if ($listaResp.Status -ne 200) {
        throw "Error al listar usuarios inactivos (HTTP $($listaResp.Status)): $($listaResp.BodyText)"
    }
    $usuarioDemo = @($listaResp.Json) | Where-Object { $_.email -eq $ClienteDemoEmail } | Select-Object -First 1
    if (-not $usuarioDemo) {
        throw "No se encontro el usuario $ClienteDemoEmail en el listado de inactivos."
    }

    $actResp = Invocar-Api -Metodo 'PATCH' -Ruta "/v1/usuarios/$($usuarioDemo.id)" -Cuerpo @{ estado = 'activo' } -Headers @(
        "Authorization: Bearer $tokenAdmin"
    )
    if ($actResp.Status -ne 200) {
        throw "Error al activar usuario demo (HTTP $($actResp.Status)): $($actResp.BodyText)"
    }

    # 4. Iniciar sesion ya activado
    $login2 = Invocar-Api -Metodo 'POST' -Ruta '/v1/auth/login' -Cuerpo @{
        email    = $ClienteDemoEmail
        password = $ClienteDemoPass
    }
    if ($login2.Status -ne 200 -or -not $login2.Json.accessToken) {
        throw "Fallo el login del cliente demo tras activarlo (HTTP $($login2.Status)): $($login2.BodyText)"
    }
    return $login2.Json.accessToken
}

function Esperar-ContenedorHealthy($nombreContenedor, [int]$timeoutSegundos = 45) {
    $limite = (Get-Date).AddSeconds($timeoutSegundos)
    while ((Get-Date) -lt $limite) {
        $estado = (& docker inspect --format '{{.State.Health.Status}}' $nombreContenedor 2>$null)
        if ($estado -and $estado.Trim() -eq 'healthy') {
            return $true
        }
        Start-Sleep -Seconds 2
    }
    return $false
}

# ==============================================================================
# INICIO DE LA DEMOSTRACION
# ==============================================================================
Escribir-Banner "UCH-FyD (Ferreteria Mayorista) — DEMOSTRACION PARA DEFENSA ORAL"
Escribir-Aviso "API Gateway objetivo: $GatewayUrl"

$tokenAdmin = $null
$tokenCliente = $null
$identidadDetenido = $false
$requestIdBloque3 = $null

try {
    # Verificacion previa de salud del Gateway
    Escribir-Paso "Verificando disponibilidad del API Gateway (/actuator/health)..."
    $health = Invocar-Api -Metodo 'GET' -Ruta '/actuator/health'
    if ($health.Status -ne 200) {
        throw "El API Gateway no responde 200 en /actuator/health (HTTP $($health.Status)). Ejecute 'docker compose up -d'."
    }
    Escribir-Ok "API Gateway saludable (HTTP 200)."

    # --------------------------------------------------------------------------
    # BLOQUE 1: CONCURRENCIA / 0% SOBREVENTA
    # --------------------------------------------------------------------------
    Escribir-Banner "BLOQUE 1: Concurrencia masiva y 0% sobreventa (Bloqueo Optimista @Version)"

    Escribir-Paso "Iniciando sesion como administrador..."
    $admin = Login-Admin
    $tokenAdmin = $admin.Token
    Escribir-Ok "Admin autenticado ($($admin.Email))."

    Escribir-Paso "Ajustando stock de $ArticuloConcurrencia a 5 unidades via PUT /v1/articulos/$ArticuloConcurrencia..."
    $artPrep = Actualizar-StockArticulo -tokenAdmin $tokenAdmin -codigo $ArticuloConcurrencia -nuevoStock 5
    Escribir-Ok "$($artPrep.codigo) ($($artPrep.nombre)) configurado con stock = $($artPrep.stock)."

    Escribir-Paso "Asegurando cliente activo ($ClienteDemoEmail) y obteniendo JWT RS256..."
    $tokenCliente = Asegurar-ClienteActivo -tokenAdmin $tokenAdmin
    Escribir-Ok "Cliente activo autenticado con Access Token RS256."

    Escribir-Paso "Disparando 15 POST /v1/pedidos simultaneos (1 unidad de $ArticuloConcurrencia cada uno)..."
    $archivoPedidoConc = [System.IO.Path]::GetTempFileName()
    [System.IO.File]::WriteAllText(
        $archivoPedidoConc,
        ("{`"items`":[{`"codigoArticulo`":`"$ArticuloConcurrencia`",`"cantidad`":1}]}"),
        [System.Text.UTF8Encoding]::new($false)
    )

    try {
        $jobs = 1..15 | ForEach-Object {
            Start-Job -ArgumentList $GatewayUrl, $tokenCliente, $archivoPedidoConc, $_ -ScriptBlock {
                param($gw, $tok, $bodyFile, $idx)
                $idemKey = [guid]::NewGuid().ToString()
                $tmpOut = [System.IO.Path]::GetTempFileName()
                try {
                    $code = (& curl.exe -sS -o $tmpOut -w '%{http_code}' `
                        -X POST "$gw/v1/pedidos" `
                        -H "Content-Type: application/json" `
                        -H "Authorization: Bearer $tok" `
                        -H "Idempotency-Key: $idemKey" `
                        --data-binary "@$bodyFile") -join ''
                    $body = [System.IO.File]::ReadAllText($tmpOut, [System.Text.Encoding]::UTF8)
                    [pscustomobject]@{
                        Indice = $idx
                        Status = [int]$code
                        Body   = $body
                    }
                }
                finally {
                    Remove-Item $tmpOut -ErrorAction SilentlyContinue
                }
            }
        }

        $respuestasConc = $jobs | Wait-Job | Receive-Job
        $jobs | Remove-Job
    }
    finally {
        Remove-Item $archivoPedidoConc -ErrorAction SilentlyContinue
    }

    $exitosos201 = @($respuestasConc | Where-Object { $_.Status -eq 201 })
    $conflictos409 = @($respuestasConc | Where-Object { $_.Status -eq 409 })
    $otrosCodigos = @($respuestasConc | Where-Object { $_.Status -ne 201 -and $_.Status -ne 409 })

    Write-Host ""
    Write-Host "  Resultados de los 15 pedidos concurrentes:" -ForegroundColor White
    Write-Host ("    - HTTP 201 Created  (pedidos confirmados) : {0}" -f $exitosos201.Count) -ForegroundColor Green
    Write-Host ("    - HTTP 409 Conflict (stock agotado)       : {0}" -f $conflictos409.Count) -ForegroundColor Yellow
    if ($otrosCodigos.Count -gt 0) {
        $agrupados = ($otrosCodigos | Group-Object Status | ForEach-Object { "HTTP $($_.Name): $($_.Count)" }) -join ', '
        Write-Host "    - Otros codigos inesperados               : $agrupados" -ForegroundColor Red
    }

    if ($conflictos409.Count -gt 0) {
        try {
            $muestra409 = $conflictos409[0].Body | ConvertFrom-Json
            Escribir-Aviso "Muestra RFC 9457 del 409 -> title='$($muestra409.title)', detail='$($muestra409.detail)'"
        } catch {}
    }

    $artDespues = Obtener-ArticuloFresco $ArticuloConcurrencia
    Write-Host ("    - Stock final real de {0,-10}          : {1}" -f $ArticuloConcurrencia, $artDespues.stock) -ForegroundColor Cyan

    if ($exitosos201.Count -eq 5 -and $conflictos409.Count -eq 10 -and $artDespues.stock -eq 0) {
        Escribir-Ok "BLOQUE 1 SUPERADO: 5 exitosos (201), 10 rechazados (409 'Stock agotado'), stock final = 0 (0% sobreventa)."
        $resultados['Bloque 1 - Concurrencia (0% sobreventa)'] = $true
    }
    else {
        Escribir-Fallo "BLOQUE 1 FALLIDO: esperado 5x201, 10x409 y stock=0; obtenido $($exitosos201.Count)x201, $($conflictos409.Count)x409 y stock=$($artDespues.stock)."
    }

    # --------------------------------------------------------------------------
    # BLOQUE 2: IDEMPOTENCIA (Idempotency-Key + SHA-256)
    # --------------------------------------------------------------------------
    Escribir-Banner "BLOQUE 2: Idempotencia en pedidos (Idempotency-Key + hash SHA-256)"

    $artIdemAntes = Obtener-ArticuloFresco $ArticuloGeneral
    if ($artIdemAntes.stock -lt 10) {
        Escribir-Paso "Reponiendo stock de $ArticuloGeneral a 30 para la prueba de idempotencia..."
        $artIdemAntes = Actualizar-StockArticulo -tokenAdmin $tokenAdmin -codigo $ArticuloGeneral -nuevoStock 30
    }
    $stockInicialIdem = [int]$artIdemAntes.stock
    $cantidadIdem = 2
    $claveIdem = [guid]::NewGuid().ToString()
    $cuerpoIdem = @{
        items = @(@{ codigoArticulo = $ArticuloGeneral; cantidad = $cantidadIdem })
    }

    Escribir-Paso "Stock inicial de ${ArticuloGeneral}: $stockInicialIdem unidades."
    Escribir-Paso "Enviando 1er POST /v1/pedidos ($cantidadIdem x $ArticuloGeneral) con Idempotency-Key: $claveIdem"
    $p1 = Invocar-Api -Metodo 'POST' -Ruta '/v1/pedidos' -Cuerpo $cuerpoIdem -Headers @(
        "Authorization: Bearer $tokenCliente",
        "Idempotency-Key: $claveIdem"
    )
    Write-Host ("    - 1er envio  -> HTTP {0} | Pedido: {1} | Total: `${2}" -f $p1.Status, $p1.Json.numero, $p1.Json.total) -ForegroundColor Green

    Escribir-Paso "Reenviando el MISMO POST /v1/pedidos con la MISMA Idempotency-Key..."
    $p2 = Invocar-Api -Metodo 'POST' -Ruta '/v1/pedidos' -Cuerpo $cuerpoIdem -Headers @(
        "Authorization: Bearer $tokenCliente",
        "Idempotency-Key: $claveIdem"
    )
    Write-Host ("    - 2do envio  -> HTTP {0} | Pedido: {1} | Total: `${2}" -f $p2.Status, $p2.Json.numero, $p2.Json.total) -ForegroundColor Cyan

    $artIdemDespues = Obtener-ArticuloFresco $ArticuloGeneral
    $stockFinalIdem = [int]$artIdemDespues.stock
    $descuentoReal = $stockInicialIdem - $stockFinalIdem
    Write-Host ("    - Stock {0}: {1} -> {2} (descuento real: {3} unidades; esperado: {4})" -f $ArticuloGeneral, $stockInicialIdem, $stockFinalIdem, $descuentoReal, $cantidadIdem) -ForegroundColor White

    if ($p1.Status -eq 201 -and $p2.Status -eq 200 -and $p1.Json.numero -eq $p2.Json.numero -and $descuentoReal -eq $cantidadIdem) {
        Escribir-Ok "BLOQUE 2 SUPERADO: 201 -> 200 con el mismo pedido ($($p1.Json.numero)) y un unico descuento de stock."
        $resultados['Bloque 2 - Idempotencia (Idempotency-Key)'] = $true
    }
    else {
        Escribir-Fallo "BLOQUE 2 FALLIDO: esperado 201 luego 200, mismo numero y descuento=$cantidadIdem."
    }

    # --------------------------------------------------------------------------
    # BLOQUE 3: RESILIENCIA — CIRCUIT BREAKER + CACHE JWKS
    # --------------------------------------------------------------------------
    Escribir-Banner "BLOQUE 3: Resiliencia ante caida de Identidad (Circuit Breaker + JWKS en cache)"

    Escribir-Paso "Deteniendo contenedor 'uch-fyd-identidad' (docker stop uch-fyd-identidad)..."
    & docker stop uch-fyd-identidad | Out-Null
    $identidadDetenido = $true
    $estadoStop = (& docker inspect --format '{{.State.Status}}' uch-fyd-identidad).Trim()
    Escribir-Aviso "Estado actual de uch-fyd-identidad: $estadoStop (Servicio de Identidad CAIDO)."

    Escribir-Paso "Enviando POST /v1/pedidos con JWT vigente mientras Identidad esta apagado..."
    $claveResil = [guid]::NewGuid().ToString()
    $pResil = Invocar-Api -Metodo 'POST' -Ruta '/v1/pedidos' -Cuerpo @{
        items = @(@{ codigoArticulo = $ArticuloGeneral; cantidad = 1 })
    } -Headers @(
        "Authorization: Bearer $tokenCliente",
        "Idempotency-Key: $claveResil"
    )
    $requestIdBloque3 = $pResil.RequestId

    Write-Host ("    - Respuesta con Identidad CAIDO -> HTTP {0} | Pedido: {1} | X-Request-ID: {2}" -f $pResil.Status, $pResil.Json.numero, $requestIdBloque3) -ForegroundColor Green

    Escribir-Paso "Levantando nuevamente 'uch-fyd-identidad' (docker start uch-fyd-identidad)..."
    & docker start uch-fyd-identidad | Out-Null
    $identidadDetenido = $false

    Escribir-Paso "Esperando a que 'uch-fyd-identidad' vuelva a estado healthy..."
    $sano = Esperar-ContenedorHealthy -nombreContenedor 'uch-fyd-identidad' -timeoutSegundos 45
    if ($sano) {
        Escribir-Ok "uch-fyd-identidad volvio a estado 'healthy'."
    }
    else {
        Escribir-Fallo "Timeout esperando a que uch-fyd-identidad vuelva a estar healthy."
    }

    if ($pResil.Status -eq 201 -and -not [string]::IsNullOrWhiteSpace($requestIdBloque3) -and $sano) {
        Escribir-Ok "BLOQUE 3 SUPERADO: las compras continuaron (201) con Identidad caido gracias a la cache JWKS + Circuit Breaker."
        $resultados['Bloque 3 - Resiliencia (Circuit Breaker + JWKS)'] = $true
    }
    else {
        Escribir-Fallo "BLOQUE 3 FALLIDO: status=$($pResil.Status), healthy=$sano."
    }

    # --------------------------------------------------------------------------
    # BLOQUE 4: TRAZABILIDAD DISTRIBUIDA (X-Request-ID)
    # --------------------------------------------------------------------------
    Escribir-Banner "BLOQUE 4: Trazabilidad distribuida de punta a punta (X-Request-ID)"

    Escribir-Paso "Buscando X-Request-ID '$requestIdBloque3' en los logs JSON de Gateway y Ventas..."
    # Pequeña pausa de 1s para asegurar flush de logs en stdout de Docker
    Start-Sleep -Seconds 1

    $logsGateway = @(& docker logs --tail 200 uch-fyd-gateway 2>&1 | Select-String -SimpleMatch $requestIdBloque3)
    $logsVentas  = @(& docker logs --tail 200 uch-fyd-ventas 2>&1 | Select-String -SimpleMatch $requestIdBloque3)

    Write-Host ""
    Write-Host "  [uch-fyd-gateway] Coincidencias encontradas: $($logsGateway.Count)" -ForegroundColor Cyan
    foreach ($l in $logsGateway) {
        Write-Host "    $($l.Line)" -ForegroundColor DarkGray
    }

    Write-Host ""
    Write-Host "  [uch-fyd-ventas]  Coincidencias encontradas: $($logsVentas.Count)" -ForegroundColor Cyan
    foreach ($l in $logsVentas) {
        Write-Host "    $($l.Line)" -ForegroundColor DarkGray
    }
    Write-Host ""

    if ($logsGateway.Count -gt 0 -and $logsVentas.Count -gt 0) {
        Escribir-Ok "BLOQUE 4 SUPERADO: el mismo X-Request-ID ($requestIdBloque3) traza la peticion en Gateway y Ventas."
        $resultados['Bloque 4 - Trazabilidad distribuida (X-Request-ID)'] = $true
    }
    else {
        Escribir-Fallo "BLOQUE 4 FALLIDO: faltan coincidencias en logs (gateway=$($logsGateway.Count), ventas=$($logsVentas.Count))."
    }

    # --------------------------------------------------------------------------
    # BLOQUE 5: ASISTENTE DE COMPRAS CON IA
    # --------------------------------------------------------------------------
    Escribir-Banner "BLOQUE 5: Asistente de Compras con IA (POST /v1/asistente/recomendar)"

    $consultaIA = "Necesito armar una bajada de agua con canos de PVC de 110mm, codos de 110 y 2 surtidores"
    $presupuestoIA = 150000
    Escribir-Paso "Consulta: `"$consultaIA`" (presupuesto maximo: `$$presupuestoIA)"

    $respIA = Invocar-Api -Metodo 'POST' -Ruta '/v1/asistente/recomendar' -Cuerpo @{
        consulta          = $consultaIA
        presupuestoMaximo = $presupuestoIA
    } -Headers @(
        "Authorization: Bearer $tokenCliente"
    )

    if ($respIA.Status -eq 200 -and $respIA.Json) {
        $origenColor = if ($respIA.Json.origen -eq 'IA') { 'Green' } else { 'Yellow' }
        Write-Host ""
        Write-Host ("    - HTTP Status      : {0}" -f $respIA.Status) -ForegroundColor Green
        Write-Host ("    - Origen           : {0}" -f $respIA.Json.origen) -ForegroundColor $origenColor
        Write-Host ("    - Explicacion      : {0}" -f $respIA.Json.explicacion) -ForegroundColor White
        Write-Host ("    - Importe estimado : `${0}" -f $respIA.Json.importeEstimado) -ForegroundColor Cyan
        Write-Host "    - Items sugeridos  :" -ForegroundColor White
        foreach ($item in @($respIA.Json.itemsSugeridos)) {
            Write-Host ("        * [{0}] {1} x{2} -> `${3}" -f $item.codigoArticulo, $item.nombre, $item.cantidad, $item.subtotal) -ForegroundColor Gray
        }
        Write-Host ""

        if (($respIA.Json.origen -eq 'IA' -or $respIA.Json.origen -eq 'FALLBACK') -and @($respIA.Json.itemsSugeridos).Count -gt 0) {
            Escribir-Ok "BLOQUE 5 SUPERADO: recomendacion valida generada (origen: $($respIA.Json.origen), $(@($respIA.Json.itemsSugeridos).Count) articulos)."
            $resultados['Bloque 5 - Asistente de Compras IA'] = $true
        }
        else {
            Escribir-Fallo "BLOQUE 5 FALLIDO: respuesta 200 pero sin articulos sugeridos u origen inesperado."
        }
    }
    else {
        Escribir-Fallo "BLOQUE 5 FALLIDO: HTTP $($respIA.Status) -> $($respIA.BodyText)"
    }
}
catch {
    Write-Host ""
    Escribir-Fallo "Error inesperado durante la demostracion: $($_.Exception.Message)"
}
finally {
    Escribir-Banner "LIMPIEZA Y RESTAURACION (para que la demo sea 100% repetible)"

    if ($identidadDetenido) {
        Escribir-Aviso "Asegurando que uch-fyd-identidad quede encendido tras interrupcion..."
        & docker start uch-fyd-identidad | Out-Null
        [void](Esperar-ContenedorHealthy -nombreContenedor 'uch-fyd-identidad' -timeoutSegundos 45)
    }

    if ($tokenAdmin) {
        try {
            $restaurado = Actualizar-StockArticulo -tokenAdmin $tokenAdmin -codigo $ArticuloConcurrencia -nuevoStock $StockRestauracion
            Escribir-Ok "Stock de $($restaurado.codigo) restaurado a $($restaurado.stock) unidades."
        }
        catch {
            Escribir-Fallo "No se pudo restaurar el stock de ${ArticuloConcurrencia}: $($_.Exception.Message)"
        }
    }
}

# ==============================================================================
# RESUMEN FINAL
# ==============================================================================
Escribir-Banner "RESUMEN FINAL DE LA DEMOSTRACION"
$todosOk = $true
foreach ($entrada in $resultados.GetEnumerator()) {
    if ($entrada.Value) {
        Write-Host ("  [PASS] {0}" -f $entrada.Key) -ForegroundColor Green
    }
    else {
        Write-Host ("  [FAIL] {0}" -f $entrada.Key) -ForegroundColor Red
        $todosOk = $false
    }
}
Write-Host ""

if ($todosOk) {
    Write-Host "  >>> TODOS LOS BLOQUES PASARON EN VERDE (5/5) — LISTO PARA LA DEFENSA ORAL <<<" -ForegroundColor Green
    exit 0
}
else {
    Write-Host "  >>> UNO O MAS BLOQUES FALLARON — REVISAR SALIDA ANTERIOR <<<" -ForegroundColor Red
    exit 1
}
