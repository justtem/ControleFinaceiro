package com.Projeto.Financeiro.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.Projeto.Financeiro.model.Categoria;
import com.Projeto.Financeiro.model.TipoCategoria;

@Repository
public interface CategoriaRepository extends JpaRepository<Categoria, Long> {

    List<Categoria> findAllByUsuario_Id(long usuarioId);

    Optional<Categoria> findByIdAndUsuario_Id(Long id, long usuarioId);

    boolean existsByIdAndUsuario_Id(Long id, long usuarioId);

    boolean existsByNomeIgnoreCaseAndTipoAndUsuario_Id(String nome, TipoCategoria tipo, long usuarioId);

    boolean existsByNomeIgnoreCaseAndTipoAndUsuario_IdAndIdNot(String nome, TipoCategoria tipo, long usuarioId, Long id);

    void deleteAllByUsuario_Id(long usuarioId);
}