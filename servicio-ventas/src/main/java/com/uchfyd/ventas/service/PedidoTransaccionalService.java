package com.uchfyd.ventas.service;

import com.uchfyd.ventas.controller.dto.CrearPedidoRequest;
import com.uchfyd.ventas.controller.dto.PedidoResponse;
import com.uchfyd.ventas.domain.Articulo;
import com.uchfyd.ventas.domain.Pedido;
import com.uchfyd.ventas.domain.RegistroIdempotencia;
import com.uchfyd.ventas.domain.exception.IdempotenciaConflictoException;
import com.uchfyd.ventas.domain.exception.RecursoNoEncontradoException;
import com.uchfyd.ventas.repository.ArticuloRepository;
import com.uchfyd.ventas.repository.PedidoRepository;
import com.uchfyd.ventas.repository.RegistroIdempotenciaRepository;
import com.uchfyd.ventas.security.UsuarioAutenticado;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Year;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Ejecuta la transacción ACID breve de confirmación de pedido contra PostgreSQL (Restricción R3).
 *
 * Separado de ConfirmarPedidoService para que cada intento (y el reintento automático de
 * Bloqueo Optimista - ADR 2) corra en una transacción independiente (REQUIRES_NEW) leyendo
 * siempre el stock y la versión frescos desde PostgreSQL, jamás desde caché.
 */
@Service
public class PedidoTransaccionalService {

    public record ResultadoConfirmacion(PedidoResponse pedido, boolean esReintentoIdempotente) {
    }

    private final ArticuloRepository articuloRepository;
    private final PedidoRepository pedidoRepository;
    private final RegistroIdempotenciaRepository idempotenciaRepository;

    public PedidoTransaccionalService(
            ArticuloRepository articuloRepository,
            PedidoRepository pedidoRepository,
            RegistroIdempotenciaRepository idempotenciaRepository
    ) {
        this.articuloRepository = articuloRepository;
        this.pedidoRepository = pedidoRepository;
        this.idempotenciaRepository = idempotenciaRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ResultadoConfirmacion ejecutarEnTransaccion(
            UsuarioAutenticado usuario,
            String idempotencyKey,
            String hashCuerpo,
            CrearPedidoRequest request
    ) {
        // 1. Verificar idempotencia (ADR 10): misma key + mismo cuerpo -> 200 OK; distinto cuerpo -> 422
        Optional<RegistroIdempotencia> existente = idempotenciaRepository.findByIdempotencyKey(idempotencyKey);
        if (existente.isPresent()) {
            RegistroIdempotencia registro = existente.get();
            if (!registro.getHashCuerpo().equals(hashCuerpo)) {
                throw new IdempotenciaConflictoException(
                        "La cabecera Idempotency-Key '" + idempotencyKey
                                + "' ya fue utilizada con un cuerpo de pedido diferente."
                );
            }
            Pedido pedidoOriginal = pedidoRepository.findByNumero(registro.getNumeroPedido())
                    .orElseThrow(() -> new RecursoNoEncontradoException(
                            "No se encontró el pedido original asociado a la Idempotency-Key."));
            return new ResultadoConfirmacion(PedidoResponse.desdeEntidad(pedidoOriginal), true);
        }

        // 2. Consolidar cantidades por código y ordenar alfabéticamente (evita deadlocks)
        Map<String, Integer> cantidadesPorCodigo = new TreeMap<>();
        for (CrearPedidoRequest.LineaPedidoRequest item : request.items()) {
            String codigo = item.codigoArticulo().trim().toUpperCase();
            cantidadesPorCodigo.merge(codigo, item.cantidad(), Integer::sum);
        }

        // 3. Generar número de negocio atómico con secuencia de PostgreSQL
        Long secuencia = pedidoRepository.siguienteSecuenciaNumero();
        String numeroPedido = String.format("PED-%d-%05d", Year.now().getValue(), secuencia);

        // 4. Crear pedido usando sub y name extraídos localmente del JWT
        Pedido pedido = new Pedido(numeroPedido, usuario.sub(), usuario.name());

        // 5. Leer stock REAL desde PostgreSQL (nunca desde caché), validar y descontar con @Version
        for (Map.Entry<String, Integer> entry : cantidadesPorCodigo.entrySet()) {
            String codigo = entry.getKey();
            int cantidad = entry.getValue();

            Articulo articulo = articuloRepository.findByCodigoIgnoreCase(codigo)
                    .orElseThrow(() -> new RecursoNoEncontradoException(
                            "No existe el artículo con código '" + codigo + "'."));

            // Regla de dominio: valida stock >= cantidad y descuenta; si no alcanza lanza 409
            articulo.descontarStock(cantidad);
            pedido.agregarLinea(articulo, cantidad);
            articuloRepository.save(articulo);
        }

        // 6. Persistir pedido y registro de idempotencia en la MISMA transacción ACID
        Pedido pedidoGuardado = pedidoRepository.save(pedido);
        RegistroIdempotencia registro = new RegistroIdempotencia(
                idempotencyKey,
                hashCuerpo,
                pedidoGuardado.getNumero()
        );
        idempotenciaRepository.save(registro);

        // Flush explícito para disparar de inmediato @Version y restricción UNIQUE dentro del try/catch
        articuloRepository.flush();
        pedidoRepository.flush();
        idempotenciaRepository.flush();

        return new ResultadoConfirmacion(PedidoResponse.desdeEntidad(pedidoGuardado), false);
    }
}
