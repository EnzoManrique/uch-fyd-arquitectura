package com.uchfyd.ventas.domain;

import com.uchfyd.ventas.domain.exception.PeticionInvalidaException;
import com.uchfyd.ventas.domain.exception.StockAgotadoException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Entidad de dominio: Artículo de ferretería mayorista.
 *
 * Protegida con Bloqueo Optimista (@Version - ADR 2) para garantizar 0% de sobreventa
 * bajo concurrencia en PostgreSQL (Restricción R3).
 */
@Entity
@Table(name = "articulos")
public class Articulo {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 50)
    private String codigo;

    @Column(nullable = false, length = 150)
    private String nombre;

    @Column(length = 500)
    private String descripcion;

    @Column(nullable = false, length = 80)
    private String categoria;

    @Column(name = "precio_unitario", nullable = false, precision = 12, scale = 2)
    private BigDecimal precioUnitario;

    @Column(nullable = false)
    private Integer stock;

    @Column(nullable = false)
    private boolean activo = true;

    @Column(name = "imagen_url", length = 500)
    private String imagenUrl;

    /**
     * Columna de versión para Bloqueo Optimista (ADR 2).
     * Hibernate ejecuta: UPDATE articulos SET stock=?, version=version+1 WHERE id=? AND version=?
     */
    @Version
    @Column(nullable = false)
    private Long version;

    protected Articulo() {
        // Requerido por JPA
    }

    public Articulo(
            String codigo,
            String nombre,
            String descripcion,
            String categoria,
            BigDecimal precioUnitario,
            Integer stock,
            boolean activo
    ) {
        this(codigo, nombre, descripcion, categoria, precioUnitario, stock, activo, null);
    }

    public Articulo(
            String codigo,
            String nombre,
            String descripcion,
            String categoria,
            BigDecimal precioUnitario,
            Integer stock,
            boolean activo,
            String imagenUrl
    ) {
        validarDatos(codigo, nombre, categoria, precioUnitario, stock);
        this.codigo = codigo.trim().toUpperCase();
        this.nombre = nombre.trim();
        this.descripcion = descripcion != null ? descripcion.trim() : null;
        this.categoria = categoria.trim();
        this.precioUnitario = precioUnitario.setScale(2, RoundingMode.HALF_UP);
        this.stock = stock;
        this.activo = activo;
        this.imagenUrl = normalizarImagenUrl(imagenUrl);
    }

    /**
     * Regla de dominio: descuenta stock validando disponibilidad real.
     * Lanza StockAgotadoException (409 Conflict) si el artículo está inactivo o no alcanza el stock.
     */
    public void descontarStock(int cantidad) {
        if (cantidad <= 0) {
            throw new PeticionInvalidaException("La cantidad solicitada debe ser mayor a cero.");
        }
        if (!this.activo) {
            throw new StockAgotadoException(
                    "El artículo " + this.codigo + " no se encuentra disponible para la venta."
            );
        }
        if (this.stock < cantidad) {
            throw new StockAgotadoException(
                    "No hay stock suficiente para el artículo " + this.codigo
                            + " (solicitado: " + cantidad + ", disponible: " + this.stock + ")."
            );
        }
        this.stock -= cantidad;
    }

    public void actualizarDatos(
            String nombre,
            String descripcion,
            String categoria,
            BigDecimal precioUnitario,
            Integer stock,
            boolean activo,
            String imagenUrl
    ) {
        validarDatos(this.codigo, nombre, categoria, precioUnitario, stock);
        this.nombre = nombre.trim();
        this.descripcion = descripcion != null ? descripcion.trim() : null;
        this.categoria = categoria.trim();
        this.precioUnitario = precioUnitario.setScale(2, RoundingMode.HALF_UP);
        this.stock = stock;
        this.activo = activo;
        this.imagenUrl = normalizarImagenUrl(imagenUrl);
    }

    /**
     * Asigna una imagen por defecto solo si el artículo aún no tiene una definida.
     * Usado por DataSeeder para poblar imagenUrl de forma idempotente sin pisar cambios del admin.
     */
    public boolean asignarImagenSiVacia(String nuevaImagenUrl) {
        if (this.imagenUrl != null && !this.imagenUrl.isBlank()) {
            return false;
        }
        String normalizada = normalizarImagenUrl(nuevaImagenUrl);
        if (normalizada == null) {
            return false;
        }
        this.imagenUrl = normalizada;
        return true;
    }

    private static String normalizarImagenUrl(String valor) {
        if (valor == null) {
            return null;
        }
        String limpio = valor.trim();
        return limpio.isEmpty() ? null : limpio;
    }

    private void validarDatos(
            String codigo,
            String nombre,
            String categoria,
            BigDecimal precioUnitario,
            Integer stock
    ) {
        if (codigo == null || codigo.isBlank()) {
            throw new PeticionInvalidaException("El código del artículo es obligatorio.");
        }
        if (nombre == null || nombre.isBlank()) {
            throw new PeticionInvalidaException("El nombre del artículo es obligatorio.");
        }
        if (categoria == null || categoria.isBlank()) {
            throw new PeticionInvalidaException("La categoría del artículo es obligatoria.");
        }
        if (precioUnitario == null || precioUnitario.compareTo(BigDecimal.ZERO) <= 0) {
            throw new PeticionInvalidaException("El precio unitario debe ser mayor a cero.");
        }
        if (stock == null || stock < 0) {
            throw new PeticionInvalidaException("El stock no puede ser negativo.");
        }
    }

    public Long getId() { return id; }
    public String getCodigo() { return codigo; }
    public String getNombre() { return nombre; }
    public String getDescripcion() { return descripcion; }
    public String getCategoria() { return categoria; }
    public BigDecimal getPrecioUnitario() { return precioUnitario; }
    public Integer getStock() { return stock; }
    public boolean isActivo() { return activo; }
    public String getImagenUrl() { return imagenUrl; }
    public Long getVersion() { return version; }
}
