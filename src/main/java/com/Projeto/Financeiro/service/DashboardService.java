package com.Projeto.Financeiro.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.Projeto.Financeiro.dto.DashboardResponse;
import com.Projeto.Financeiro.dto.DespesaCategoriaResponse;
import com.Projeto.Financeiro.dto.LancamentoResponse;
import com.Projeto.Financeiro.model.StatusLancamento;
import com.Projeto.Financeiro.model.TipoLancamento;
import com.Projeto.Financeiro.repository.ContaRepository;
import com.Projeto.Financeiro.repository.LancamentoRepository;

@Service
@Transactional(readOnly = true)
public class DashboardService {

    private final LancamentoRepository lancamentoRepository;
    private final ContaRepository contaRepository;

    public DashboardService(
            LancamentoRepository lancamentoRepository,
            ContaRepository contaRepository) {
        this.lancamentoRepository = lancamentoRepository;
        this.contaRepository = contaRepository;
    }

    // Resumo geral do Dashboard (se não informar datas, usa o mês atual)
    public DashboardResponse obterResumo(long usuarioId, LocalDate dataInicio, LocalDate dataFim) {

        LocalDate[] intervalo = resolverIntervaloDatas(dataInicio, dataFim);
        LocalDate inicio = intervalo[0];
        LocalDate fim = intervalo[1];

        // 1. Saldo Total Consolidado das contas ativas acumulado até a data final do período consultado
        BigDecimal saldoInicialAtivas = contaRepository.somarSaldoInicialContasAtivas(usuarioId);
        BigDecimal receitasAteFim = lancamentoRepository.somarValoresContasAtivasAteData(
                usuarioId, TipoLancamento.RECEITA, StatusLancamento.PAGO, fim);
        BigDecimal despesasAteFim = lancamentoRepository.somarValoresContasAtivasAteData(
                usuarioId, TipoLancamento.DESPESA, StatusLancamento.PAGO, fim);
        BigDecimal saldoTotal = saldoInicialAtivas
                .add(receitasAteFim)
                .subtract(despesasAteFim);

        // 2. Total de Receitas Pagas no período
        BigDecimal receitasPeriodo = lancamentoRepository.somarValoresPorPeriodo(
                usuarioId, TipoLancamento.RECEITA, StatusLancamento.PAGO, inicio, fim);

        // 3. Total de Despesas Pagas no período
        BigDecimal despesasPeriodo = lancamentoRepository.somarValoresPorPeriodo(
                usuarioId, TipoLancamento.DESPESA, StatusLancamento.PAGO, inicio, fim);

        // 4. Resultado Financeiro do período (Receitas - Despesas)
        BigDecimal resultadoFinanceiro = receitasPeriodo.subtract(despesasPeriodo);

        // 5. Total de Despesas Pendentes no período
        BigDecimal despesasPendentes = lancamentoRepository.somarValoresPorPeriodo(
                usuarioId, TipoLancamento.DESPESA, StatusLancamento.PENDENTE, inicio, fim);

        // 6. Gráfico de Despesas por Categoria no período
        List<DespesaCategoriaResponse> despesasPorCategoria =
                lancamentoRepository.somarDespesasPorCategoriaNoPeriodo(usuarioId, inicio, fim);

        // 7. Histórico das 5 movimentações mais recentes dentro do período consultado
        List<LancamentoResponse> ultimasMovimentacoes = lancamentoRepository
                .findTop5ByUsuario_IdAndDataBetweenOrderByDataDescIdDesc(usuarioId, inicio, fim)
                .stream()
                .map(l -> new LancamentoResponse(
                    l.getId(),
                    l.getDescricao(),
                    l.getValor(),
                    l.getTipo(),
                    l.getData(),
                    l.getDataVencimento(),
                    l.getStatus(),
                    l.getCategoria().getId(),
                    l.getCategoria().getNome(),
                    l.getConta().getId(),
                    l.getConta().getNome()
                ))
                .toList();

        return new DashboardResponse(
            inicio,
            fim,
            saldoTotal,
            receitasPeriodo,
            despesasPeriodo,
            resultadoFinanceiro,
            despesasPendentes,
            despesasPorCategoria,
            ultimasMovimentacoes
        );
    }

    // Consultar apenas despesas por categoria no período (GET /dashboard/categorias)
    public List<DespesaCategoriaResponse> obterDespesasPorCategoria(
            long usuarioId, LocalDate dataInicio, LocalDate dataFim) {

        LocalDate[] intervalo = resolverIntervaloDatas(dataInicio, dataFim);

        return lancamentoRepository.somarDespesasPorCategoriaNoPeriodo(
                usuarioId, intervalo[0], intervalo[1]);
    }

    private LocalDate[] resolverIntervaloDatas(LocalDate dataInicio, LocalDate dataFim) {
        LocalDate hoje = LocalDate.now();
        LocalDate inicio;
        LocalDate fim;

        if (dataInicio != null && dataFim != null) {
            inicio = dataInicio;
            fim = dataFim;
        } else if (dataInicio != null) {
            inicio = dataInicio;
            fim = dataInicio.withDayOfMonth(dataInicio.lengthOfMonth());
        } else if (dataFim != null) {
            inicio = dataFim.withDayOfMonth(1);
            fim = dataFim;
        } else {
            inicio = hoje.withDayOfMonth(1);
            fim = hoje.withDayOfMonth(hoje.lengthOfMonth());
        }

        if (fim.isBefore(inicio)) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "A data final não pode ser anterior à data inicial"
            );
        }

        return new LocalDate[] { inicio, fim };
    }

    // Consultar resumo de um mês e ano específicos (GET /dashboard/mensal?ano=2026&mes=11)
    public DashboardResponse obterResumoMensal(long usuarioId, Integer ano, Integer mes) {

        LocalDate hoje = LocalDate.now();
        int anoConsulta = (ano != null) ? ano : hoje.getYear();
        int mesConsulta = (mes != null) ? mes : hoje.getMonthValue();

        if (anoConsulta < 1900 || anoConsulta > 2100) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "O ano deve ser um valor entre 1900 e 2100"
            );
        }

        if (mesConsulta < 1 || mesConsulta > 12) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "O mês deve ser um valor entre 1 e 12"
            );
        }

        LocalDate inicio = LocalDate.of(anoConsulta, mesConsulta, 1);
        LocalDate fim = inicio.withDayOfMonth(inicio.lengthOfMonth());

        return obterResumo(usuarioId, inicio, fim);
    }
}