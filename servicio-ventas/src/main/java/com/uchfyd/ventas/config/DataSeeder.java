package com.uchfyd.ventas.config;

import com.uchfyd.ventas.domain.Articulo;
import com.uchfyd.ventas.repository.ArticuloRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * Seed de ferretería mayorista (~45 artículos). Es IDEMPOTENTE:
 * - En cada arranque inserta solo los códigos que todavía no existen.
 * - Si un artículo ya existe pero tiene imagenUrl nula o vacía, le asigna el SVG local
 *   correspondiente a su rubro (/assets/productos/...).
 * - Nunca borra ni modifica stock, precios ni pedidos existentes.
 */
@Component
public class DataSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);
    private final ArticuloRepository repo;
    private int insertados = 0;
    private int imagenesAsignadas = 0;

    public DataSeeder(ArticuloRepository repo) {
        this.repo = repo;
    }

    @Override
    public void run(String... args) {
        insertados = 0;
        imagenesAsignadas = 0;
        // codigo, nombre, descripcion, categoria, precio, stock

        // --- Caños PVC (desagüe / cloacal) ---
        guardar("PVC-110-4M", "Caño PVC 110mm x 4m", "Caño cloacal PVC 110 mm, largo 4 metros", "Caños PVC", "18500.00", 200);
        guardar("PVC-63-4M", "Caño PVC 63mm x 4m", "Caño PVC 63 mm para desagüe", "Caños PVC", "9800.00", 150);
        guardar("PVC-40-3M", "Caño PVC 40mm x 3m", "Caño PVC 40 mm para desagüe de pileta", "Caños PVC", "5200.00", 5); // stock=5: prueba de concurrencia
        guardar("PVC-50-3M", "Caño PVC 50mm x 3m", "Caño PVC 50 mm para desagüe de lavatorio y bacha", "Caños PVC", "6900.00", 180);
        guardar("PVC-110-3M", "Caño PVC 110mm x 3m", "Caño cloacal PVC 110 mm, largo 3 metros", "Caños PVC", "14200.00", 120);
        // --- Codos, tes y cuplas PVC ---
        guardar("CODO-110-90", "Codo PVC 110mm a 90°", "Codo cloacal PVC 110 mm", "Codos", "3400.00", 300);
        guardar("CODO-110-45", "Codo PVC 110mm a 45°", "Codo cloacal PVC 110 mm a 45 grados", "Codos", "3100.00", 300);
        guardar("CODO-63-45", "Codo PVC 63mm a 45°", "Codo PVC 63 mm a 45 grados", "Codos", "1900.00", 300);
        guardar("CODO-63-90", "Codo PVC 63mm a 90°", "Codo PVC 63 mm a 90 grados", "Codos", "2100.00", 300);
        guardar("CODO-50-90", "Codo PVC 50mm a 90°", "Codo PVC 50 mm a 90 grados", "Codos", "1500.00", 300);
        guardar("CODO-40-90", "Codo PVC 40mm a 90°", "Codo PVC 40 mm a 90 grados", "Codos", "1100.00", 300);
        guardar("TE-110", "Te PVC 110mm", "Te cloacal PVC 110 mm", "Tes y Cuplas", "4800.00", 200);
        guardar("TE-63", "Te PVC 63mm", "Te PVC 63 mm para desagüe", "Tes y Cuplas", "2600.00", 200);
        guardar("TE-50", "Te PVC 50mm", "Te PVC 50 mm para desagüe", "Tes y Cuplas", "2000.00", 200);
        guardar("CUPLA-110", "Cupla PVC 110mm", "Cupla cloacal PVC 110 mm", "Tes y Cuplas", "2900.00", 250);
        guardar("CUPLA-63", "Cupla PVC 63mm", "Cupla PVC 63 mm para desagüe", "Tes y Cuplas", "1600.00", 250);
        // --- Adhesivos y selladores ---
        guardar("ADH-PVC-250", "Adhesivo para PVC 250cc", "Adhesivo para unión de caños y accesorios PVC, lata 250 cc", "Adhesivos y Selladores", "6200.00", 150);
        guardar("ADH-PVC-1000", "Adhesivo para PVC 1000cc", "Adhesivo para unión de caños y accesorios PVC, lata 1 litro", "Adhesivos y Selladores", "19800.00", 60);
        guardar("CINTA-TEFLON-12", "Cinta teflón 12mm x 10m", "Cinta de teflón para sellado de roscas", "Adhesivos y Selladores", "850.00", 500);
        guardar("SELLAROSCA-100", "Sellarosca 100g", "Sellador de roscas para agua y gas, pomo 100 g", "Adhesivos y Selladores", "4300.00", 120);
        // --- Termofusión PPR ---
        guardar("CANO-PPR-20", "Cañería PPR 20mm x 4m", "Cañería termofusión PPR para agua caliente y fría", "Cañerías", "6400.00", 250);
        guardar("CANO-PPR-25", "Cañería PPR 25mm x 4m", "Cañería termofusión PPR 25 mm", "Cañerías", "8900.00", 250);
        guardar("CANO-PPR-32", "Cañería PPR 32mm x 4m", "Cañería termofusión PPR 32 mm", "Cañerías", "13600.00", 200);
        guardar("PPR-CODO-20-90", "Codo termofusión 20mm a 90°", "Codo PPR termofusión 20 mm a 90 grados", "Accesorios Termofusión", "950.00", 400);
        guardar("PPR-CODO-25-90", "Codo termofusión 25mm a 90°", "Codo PPR termofusión 25 mm a 90 grados", "Accesorios Termofusión", "1250.00", 400);
        guardar("PPR-CODO-32-90", "Codo termofusión 32mm a 90°", "Codo PPR termofusión 32 mm a 90 grados", "Accesorios Termofusión", "1900.00", 300);
        guardar("PPR-TE-20", "Te termofusión 20mm", "Te PPR termofusión 20 mm", "Accesorios Termofusión", "1200.00", 400);
        guardar("PPR-TE-25", "Te termofusión 25mm", "Te PPR termofusión 25 mm", "Accesorios Termofusión", "1600.00", 400);
        guardar("PPR-CUPLA-20", "Cupla termofusión 20mm", "Cupla PPR termofusión 20 mm", "Accesorios Termofusión", "700.00", 400);
        guardar("PPR-LLAVE-20", "Llave de paso termofusión 20mm", "Llave de paso a esfera PPR termofusión 20 mm", "Accesorios Termofusión", "5400.00", 100);
        // --- Surtidores, canillas y llaves de paso ---
        guardar("SURT-GAS-10", "Surtidor de gas 10kg", "Surtidor para garrafa de 10 kg", "Surtidores", "12800.00", 80);
        guardar("SURT-AGUA-1", "Surtidor de agua 1 pulgada", "Surtidor de agua de bronce 1\"", "Surtidores", "21000.00", 60);
        guardar("SURT-AGUA-34", "Surtidor de agua 3/4 pulgada", "Surtidor de agua de bronce 3/4\"", "Surtidores", "16500.00", 70);
        guardar("CANILLA-JARDIN-12", "Canilla de jardín 1/2\"", "Canilla de bronce para jardín con pico para manguera", "Canillas", "8700.00", 90);
        guardar("CANILLA-COCINA", "Canilla mezcladora de cocina", "Grifería monocomando de cocina con pico móvil", "Canillas", "38500.00", 40);
        guardar("LLAVE-ESF-12", "Llave de paso esférica 1/2\"", "Llave de paso esférica de bronce 1/2 pulgada", "Llaves de paso", "7600.00", 120);
        guardar("LLAVE-ESF-34", "Llave de paso esférica 3/4\"", "Llave de paso esférica de bronce 3/4 pulgada", "Llaves de paso", "9900.00", 100);
        guardar("LLAVE-ESF-1", "Llave de paso esférica 1\"", "Llave de paso esférica de bronce 1 pulgada", "Llaves de paso", "14500.00", 80);
        // --- Flexibles y flotantes ---
        guardar("FLEX-40", "Flexible malla acero 40cm 1/2\"", "Flexible de conexión para sanitarios, malla de acero, 40 cm", "Flexibles", "3600.00", 200);
        guardar("FLEX-60", "Flexible malla acero 60cm 1/2\"", "Flexible de conexión para sanitarios, malla de acero, 60 cm", "Flexibles", "4400.00", 200);
        guardar("FLOT-12", "Flotante para tanque 1/2\"", "Válvula flotante de bronce con esfera para tanque de agua", "Flotantes", "9200.00", 70);
        // --- Bombas y tanques de agua ---
        guardar("BOMBA-PERIF-05", "Bomba periférica 1/2 HP", "Bomba periférica para elevar agua de red a tanque, 1/2 HP", "Bombas", "89000.00", 25);
        guardar("BOMBA-CENTR-1", "Bomba centrífuga 1 HP", "Bomba centrífuga monofásica 1 HP para presurización", "Bombas", "142000.00", 15);
        guardar("TANQUE-500", "Tanque de agua tricapa 500 L", "Tanque de agua tricapa de 500 litros con tapa", "Tanques de Agua", "98000.00", 20);
        guardar("TANQUE-1000", "Tanque de agua tricapa 1000 L", "Tanque de agua tricapa de 1000 litros con tapa", "Tanques de Agua", "165000.00", 12);

        // Completar imagenUrl por rubro en cualquier artículo existente que haya quedado sin imagen
        for (Articulo existente : repo.findAll()) {
            if (existente.asignarImagenSiVacia(imagenPorRubro(existente.getCategoria()))) {
                repo.save(existente);
                imagenesAsignadas++;
            }
        }

        log.info("Seed de catálogo: {} artículos nuevos insertados, {} imágenes por rubro completadas, total en BD: {}",
                insertados, imagenesAsignadas, repo.count());
    }

    /** Idempotencia: inserta si no existe; si existe sin imagenUrl, completa solo ese campo. */
    private void guardar(String codigo, String nombre, String desc, String cat, String precio, int stock) {
        String imagenRubro = imagenPorRubro(cat);
        Optional<Articulo> existente = repo.findByCodigoIgnoreCase(codigo);
        if (existente.isPresent()) {
            Articulo art = existente.get();
            if (art.asignarImagenSiVacia(imagenRubro)) {
                repo.save(art);
                imagenesAsignadas++;
            }
            return;
        }
        repo.save(new Articulo(codigo, nombre, desc, cat, new BigDecimal(precio), stock, true, imagenRubro));
        insertados++;
    }

    /**
     * Asigna la ruta local del SVG según el rubro de ferretería mayorista.
     * Coincide con los activos estáticos servidos por el frontend en /assets/productos/.
     */
    public static String imagenPorRubro(String categoria) {
        String cat = categoria == null ? "" : categoria.trim().toLowerCase();
        if (cat.contains("termofusi") || cat.contains("ppr")) {
            return "/assets/productos/termofusion.svg";
        }
        if (cat.contains("pvc") && !cat.contains("codo") && !cat.contains("accesorio") && !cat.contains("adhesiv")) {
            return "/assets/productos/pvc.svg";
        }
        if (cat.contains("cañer") || cat.contains("caner")) {
            return "/assets/productos/termofusion.svg";
        }
        if (cat.contains("llave") || cat.contains("valvul") || cat.contains("válvul") || cat.contains("flotante")) {
            return "/assets/productos/valvula.svg";
        }
        if (cat.contains("canilla") || cat.contains("surtidor") || cat.contains("grifer")) {
            return "/assets/productos/griferia.svg";
        }
        if (cat.contains("tanque") || cat.contains("bomba")) {
            return "/assets/productos/tanque.svg";
        }
        return "/assets/productos/accesorio.svg";
    }
}