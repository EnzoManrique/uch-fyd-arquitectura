package com.uchfyd.ventas.repository;

import com.uchfyd.ventas.domain.Pedido;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface PedidoRepository extends JpaRepository<Pedido, Long> {

    Optional<Pedido> findByNumero(String numero);

    Page<Pedido> findByClienteIdOrderByFechaCreacionDesc(String clienteId, Pageable pageable);

    Page<Pedido> findAllByOrderByFechaCreacionDesc(Pageable pageable);

    @Query(value = "SELECT nextval('pedidos_numero_seq')", nativeQuery = true)
    Long siguienteSecuenciaNumero();
}
