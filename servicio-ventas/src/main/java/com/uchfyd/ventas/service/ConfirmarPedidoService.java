package com.uchfyd.ventas.service;

import com.uchfyd.ventas.controller.dto.CrearPedidoRequest;
import com.uchfyd.ventas.controller.dto.PaginaPedidosResponse;
import com.uchfyd.ventas.controller.dto.PedidoResponse;
import com.uchfyd.ventas.domain.Pedido;
import com.uchfyd.ventas.domain.RegistroIdempotencia;
import com.uchfyd.ventas.domain.exception.AccesoDenegadoException;
import com.uchfyd.ventas.domain.exception.IdempotenciaConflictoException;
import com.uchfyd.ventas.domain.exception.PeticionInvalidaException;
import com.uchfyd.ventas.domain.exception.RecursoNoEncontradoException;
import com.uchfyd.ventas.domain.exception.StockAgotadoException;
import com.uchfyd.ventas.repository.PedidoRepository;
import com.uchfyd.ventas.repository.RegistroIdempotenciaRepository;
import com.uchfyd.ventas.security.UsuarioAutenticado;
import jakarta.persistence.OptimisticLockException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Proceso de negocio de grano grueso: ConfirmarPedido (y consulta de pedidos).
 *
 * Orquesta:
 * - Idempotencia obligatoria (ADR 10): Idempotency-Key UNIQUE + SHA-256 del cuerpo.
 * - Bloqueo Optimista (ADR 2): 1 reintento automático ante conflicto de @Version; si persiste -> 409 Conflict.
 * - Invalidación de caché de catálogo al confirmar un pedido nuevo.
 */
@Service
public class ConfirmarPedidoService {

    private static final Logger log = LoggerFactory.getLogger(ConfirmarPedidoService.class);
    private static final int MAX_INTENTOS_BLOQUEO_OPTIMISTA = 2; // 1 intento inicial + 1 reintento automático

    private final PedidoTransaccionalService pedidoTransaccionalService;
    private final PedidoRepository pedidoRepository;
    private final RegistroIdempotenciaRepository idempotenciaRepository;
    private final CatalogoCache catalogoCache;

    public ConfirmarPedidoService(
            PedidoTransaccionalService pedidoTransaccionalService,
            PedidoRepository pedidoRepository,
            RegistroIdempotenciaRepository idempotenciaRepository,
            CatalogoCache catalogoCache
    ) {
        this.pedidoTransaccionalService = pedidoTransaccionalService;
        this.pedidoRepository = pedidoRepository;
        this.idempotenciaRepository = idempotenciaRepository;
        this.catalogoCache = catalogoCache;
    }

    public PedidoTransaccionalService.ResultadoConfirmacion confirmar(
            UsuarioAutenticado usuario,
            String idempotencyKey,
            CrearPedidoRequest request
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new PeticionInvalidaException("La cabecera 'Idempotency-Key' es obligatoria.");
        }

        String claveLimpia = idempotencyKey.trim();
        String hashCuerpo = calcularHashSha256(request);

        for (int intento = 1; intento <= MAX_INTENTOS_BLOQUEO_OPTIMISTA; intento++) {
            try {
                PedidoTransaccionalService.ResultadoConfirmacion resultado =
                        pedidoTransaccionalService.ejecutarEnTransaccion(
                                usuario, claveLimpia, hashCuerpo, request
                        );

                if (resultado.esReintentoIdempotente()) {
                    log.info("Reintento idempotente detectado key={} pedido={}",
                            claveLimpia, resultado.pedido().numero());
                } else {
                    catalogoCache.invalidarTodo();
                    log.info("Pedido confirmado numero={} clienteId={} total={} intento={}",
                            resultado.pedido().numero(),
                            usuario.sub(),
                            resultado.pedido().total(),
                            intento);
                }

                return resultado;

            } catch (ObjectOptimisticLockingFailureException | OptimisticLockException ex) {
                if (intento < MAX_INTENTOS_BLOQUEO_OPTIMISTA) {
                    log.warn("Conflicto de Bloqueo Optimista (@Version) en intento {}. Ejecutando 1 reintento automático.",
                            intento);
                    continue;
                }
                log.warn("Conflicto de Bloqueo Optimista persistente tras {} intentos. Rechazando con 409.", intento);
                throw new StockAgotadoException(
                        "Stock agotado o conflicto de concurrencia al confirmar el pedido. Intente nuevamente."
                );
            } catch (DataIntegrityViolationException ex) {
                // Caso borde: dos peticiones concurrentes llegaron con la MISMA Idempotency-Key
                Optional<RegistroIdempotencia> registroConcurrente =
                        idempotenciaRepository.findByIdempotencyKey(claveLimpia);
                if (registroConcurrente.isPresent()) {
                    RegistroIdempotencia reg = registroConcurrente.get();
                    if (!reg.getHashCuerpo().equals(hashCuerpo)) {
                        throw new IdempotenciaConflictoException(
                                "La cabecera Idempotency-Key '" + claveLimpia
                                        + "' ya fue utilizada con un cuerpo de pedido diferente."
                        );
                    }
                    Pedido pedidoOriginal = pedidoRepository.findByNumero(reg.getNumeroPedido())
                            .orElseThrow(() -> new RecursoNoEncontradoException(
                                    "No se encontró el pedido original asociado a la Idempotency-Key."));
                    log.info("Carrera concurrente de Idempotency-Key resuelta devolviendo pedido original {}",
                            pedidoOriginal.getNumero());
                    return new PedidoTransaccionalService.ResultadoConfirmacion(
                            PedidoResponse.desdeEntidad(pedidoOriginal), true
                    );
                }
                throw ex;
            }
        }

        throw new StockAgotadoException("Stock agotado al intentar confirmar el pedido.");
    }

    @Transactional(readOnly = true)
    public PaginaPedidosResponse listar(UsuarioAutenticado usuario, int pagina, int tamano) {
        int paginaSegura = Math.max(0, pagina);
        int tamanoSeguro = Math.min(Math.max(1, tamano), 50);
        PageRequest pageable = PageRequest.of(paginaSegura, tamanoSeguro);

        Page<Pedido> resultado = usuario.esAdmin()
                ? pedidoRepository.findAllByOrderByFechaCreacionDesc(pageable)
                : pedidoRepository.findByClienteIdOrderByFechaCreacionDesc(usuario.sub(), pageable);

        List<PedidoResponse> contenido = resultado.getContent().stream()
                .map(PedidoResponse::desdeEntidad)
                .toList();

        return new PaginaPedidosResponse(
                contenido,
                resultado.getNumber(),
                resultado.getSize(),
                resultado.getTotalElements(),
                resultado.getTotalPages()
        );
    }

    @Transactional(readOnly = true)
    public PedidoResponse obtenerPorNumero(UsuarioAutenticado usuario, String numero) {
        Pedido pedido = pedidoRepository.findByNumero(numero.trim())
                .orElseThrow(() -> new RecursoNoEncontradoException(
                        "No existe el pedido con número '" + numero + "'."));

        // Regla de autorización: solo el cliente dueño del pedido o un admin puede verlo
        if (!usuario.esAdmin() && !pedido.getClienteId().equals(usuario.sub())) {
            throw new AccesoDenegadoException("No tiene permisos para consultar el pedido '" + numero + "'.");
        }

        return PedidoResponse.desdeEntidad(pedido);
    }

    /**
     * Calcula el hash SHA-256 determinístico del cuerpo del pedido para detectar reutilización
     * de Idempotency-Key con un contenido diferente (422 Unprocessable Entity).
     */
    private String calcularHashSha256(CrearPedidoRequest request) {
        StringBuilder canonico = new StringBuilder();
        request.items().stream()
                .sorted(Comparator.comparing(i -> i.codigoArticulo().trim().toUpperCase()))
                .forEach(item -> canonico
                        .append(item.codigoArticulo().trim().toUpperCase())
                        .append(':')
                        .append(item.cantidad())
                        .append(';'));
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(canonico.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Algoritmo SHA-256 no disponible en la JVM", ex);
        }
    }
}
