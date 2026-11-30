package com.uchfyd.ventas.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Entidad de dominio: Línea de un Pedido.
 * Congela código, nombre y precio unitario vigentes al momento de la confirmación
 * y calcula el subtotal con precisión decimal (BigDecimal).
 */
@Entity
@Table(name = "lineas_pedido")
public class LineaPedido {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "pedido_id", nullable = false)
    private Pedido pedido;

    @Column(name = "codigo_articulo", nullable = false, length = 50)
    private String codigoArticulo;

    @Column(name = "nombre_articulo", nullable = false, length = 150)
    private String nombreArticulo;

    @Column(nullable = false)
    private Integer cantidad;

    @Column(name = "precio_unitario", nullable = false, precision = 12, scale = 2)
    private BigDecimal precioUnitario;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal subtotal;

    protected LineaPedido() {
        // Requerido por JPA
    }

    public LineaPedido(Pedido pedido, Articulo articulo, int cantidad) {
        this.pedido = pedido;
        this.codigoArticulo = articulo.getCodigo();
        this.nombreArticulo = articulo.getNombre();
        this.cantidad = cantidad;
        this.precioUnitario = articulo.getPrecioUnitario().setScale(2, RoundingMode.HALF_UP);
        this.subtotal = this.precioUnitario
                .multiply(BigDecimal.valueOf(cantidad))
                .setScale(2, RoundingMode.HALF_UP);
    }

    public Long getId() { return id; }
    public Pedido getPedido() { return pedido; }
    public String getCodigoArticulo() { return codigoArticulo; }
    public String getNombreArticulo() { return nombreArticulo; }
    public Integer getCantidad() { return cantidad; }
    public BigDecimal getPrecioUnitario() { return precioUnitario; }
    public BigDecimal getSubtotal() { return subtotal; }
}
