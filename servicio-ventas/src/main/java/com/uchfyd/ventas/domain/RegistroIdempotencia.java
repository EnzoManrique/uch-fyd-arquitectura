package com.uchfyd.ventas.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Registro de idempotencia de pedidos (ADR 10).
 *
 * Se persiste en la MISMA transacción ACID que el descuento de stock y la creación del pedido.
 * La restricción UNIQUE sobre idempotency_key garantiza a nivel de PostgreSQL que un reintento
 * (incluso concurrente) nunca cree un pedido duplicado.
 */
@Entity
@Table(name = "idempotencia_pedidos")
public class RegistroIdempotencia {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 128)
    private String idempotencyKey;

    @Column(name = "hash_cuerpo", nullable = false, length = 64)
    private String hashCuerpo;

    @Column(name = "numero_pedido", nullable = false, length = 30)
    private String numeroPedido;

    @Column(name = "fecha_creacion", nullable = false)
    private Instant fechaCreacion;

    protected RegistroIdempotencia() {
        // Requerido por JPA
    }

    public RegistroIdempotencia(String idempotencyKey, String hashCuerpo, String numeroPedido) {
        this.idempotencyKey = idempotencyKey;
        this.hashCuerpo = hashCuerpo;
        this.numeroPedido = numeroPedido;
        this.fechaCreacion = Instant.now();
    }

    public Long getId() { return id; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getHashCuerpo() { return hashCuerpo; }
    public String getNumeroPedido() { return numeroPedido; }
    public Instant getFechaCreacion() { return fechaCreacion; }
}
