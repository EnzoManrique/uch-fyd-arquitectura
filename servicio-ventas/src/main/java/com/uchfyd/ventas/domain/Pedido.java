package com.uchfyd.ventas.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Entidad de dominio: Pedido confirmado por un cliente mayorista.
 *
 * Almacena clienteId (claim sub) y nombreCliente (claim name) directamente desde el JWT
 * para evitar cualquier dependencia con MongoDB / Servicio de Identidad.
 * El importeTotal siempre se calcula en el backend usando BigDecimal.
 */
@Entity
@Table(name = "pedidos")
public class Pedido {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String numero;

    @Column(name = "cliente_id", nullable = false, length = 64)
    private String clienteId;

    @Column(name = "nombre_cliente", nullable = false, length = 150)
    private String nombreCliente;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EstadoPedido estado;

    @Column(name = "fecha_creacion", nullable = false)
    private Instant fechaCreacion;

    @Column(name = "importe_total", nullable = false, precision = 14, scale = 2)
    private BigDecimal importeTotal;

    @OneToMany(mappedBy = "pedido", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @OrderBy("id ASC")
    private List<LineaPedido> lineas = new ArrayList<>();

    protected Pedido() {
        // Requerido por JPA
    }

    public Pedido(String numero, String clienteId, String nombreCliente) {
        this.numero = numero;
        this.clienteId = clienteId;
        this.nombreCliente = nombreCliente;
        this.estado = EstadoPedido.CONFIRMADO;
        this.fechaCreacion = Instant.now();
        this.importeTotal = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Regla de dominio: agrega una línea de artículo y recalcula el importeTotal en el backend.
     */
    public void agregarLinea(Articulo articulo, int cantidad) {
        LineaPedido linea = new LineaPedido(this, articulo, cantidad);
        this.lineas.add(linea);
        this.importeTotal = this.importeTotal
                .add(linea.getSubtotal())
                .setScale(2, RoundingMode.HALF_UP);
    }

    public Long getId() { return id; }
    public String getNumero() { return numero; }
    public String getClienteId() { return clienteId; }
    public String getNombreCliente() { return nombreCliente; }
    public EstadoPedido getEstado() { return estado; }
    public Instant getFechaCreacion() { return fechaCreacion; }
    public BigDecimal getImporteTotal() { return importeTotal; }
    public List<LineaPedido> getLineas() { return Collections.unmodifiableList(lineas); }
}
