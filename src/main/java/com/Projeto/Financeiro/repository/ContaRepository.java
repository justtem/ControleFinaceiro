package com.Projeto.Financeiro.repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.Projeto.Financeiro.model.Conta;

@Repository
public interface ContaRepository extends JpaRepository<Conta, Long> {

    List<Conta> findAllByUsuario_Id(long usuarioId);

    Optional<Conta> findByIdAndUsuario_Id(Long id, long usuarioId);

    boolean existsByIdAndUsuario_Id(Long id, long usuarioId);

    boolean existsByNomeIgnoreCaseAndUsuario_Id(String nome, long usuarioId);

    boolean existsByNomeIgnoreCaseAndUsuario_IdAndIdNot(String nome, long usuarioId, Long id);

    @Query("""
        SELECT COALESCE(SUM(c.saldoInicial), 0)
        FROM Conta c
        WHERE c.usuario.id = :usuarioId
          AND c.ativa = true
    """)
    BigDecimal somarSaldoInicialContasAtivas(@Param("usuarioId") long usuarioId);

    void deleteAllByUsuario_Id(long usuarioId);
}