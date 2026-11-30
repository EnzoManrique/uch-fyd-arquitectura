package com.uchfyd.ventas.repository;

import com.uchfyd.ventas.domain.RegistroIdempotencia;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface RegistroIdempotenciaRepository extends JpaRepository<RegistroIdempotencia, Long> {

    Optional<RegistroIdempotencia> findByIdempotencyKey(String idempotencyKey);
}
