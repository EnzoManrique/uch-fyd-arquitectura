package com.uchfyd.ventas.repository;

import com.uchfyd.ventas.domain.Articulo;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ArticuloRepository extends JpaRepository<Articulo, Long> {

    Optional<Articulo> findByCodigoIgnoreCase(String codigo);

    boolean existsByCodigoIgnoreCase(String codigo);

    /** Artículos vendibles (activos y con stock) para el Asistente de IA. */
    java.util.List<Articulo> findByActivoTrueAndStockGreaterThanOrderByIdAsc(Integer stock);

    @Query("""
            SELECT a FROM Articulo a
            WHERE a.activo = true
              AND (:texto = '' OR LOWER(a.codigo) LIKE LOWER(CONCAT('%', :texto, '%'))
                   OR LOWER(a.nombre) LIKE LOWER(CONCAT('%', :texto, '%'))
                   OR LOWER(COALESCE(a.descripcion, '')) LIKE LOWER(CONCAT('%', :texto, '%')))
              AND (:categoria = '' OR LOWER(a.categoria) = LOWER(:categoria))
            ORDER BY a.id ASC
            """)
    Page<Articulo> buscarCatalogo(
            @Param("texto") String texto,
            @Param("categoria") String categoria,
            Pageable pageable
    );
}
