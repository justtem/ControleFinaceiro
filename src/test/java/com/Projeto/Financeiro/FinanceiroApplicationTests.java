package com.Projeto.Financeiro;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.Projeto.Financeiro.security.JwtAuthenticationFilter;

@SpringBootTest
@Transactional // Faz rollback automático ao final de cada teste para não sujar o MySQL!
class FinanceiroApplicationTests {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    private MockMvc mockMvc;

    @BeforeEach
    void configurarMockMvc() {
        this.mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .addFilters(jwtAuthenticationFilter)
                .build();
    }

    @Test
    @DisplayName("Deve testar o fluxo completo: Auth -> Categoria -> Conta -> Lançamento -> Saldo -> Dashboard")
    void deveTestarFluxoCompletoDoSistema() throws Exception {

      // 0.1. TESTAR LGPD (Art. 9º e 41): Rota pública de transparência dos Termos e DPO (GET /auth/termos-lgpd)
        mockMvc.perform(get("/auth/termos-lgpd"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.versaoTermos").value("1.0"))
                .andExpect(jsonPath("$.contatoEncarregadoDpo").exists());

        // 0.2. TESTAR LGPD (Art. 8º, § 4º): Omitir aceitouTermos não pode assumir true automático (Deve dar 400 Bad Request)
        mockMvc.perform(post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Usuario Sem Campo Termos",
                        "email": "omisso@teste.com",
                        "senha": "senhaSegura123"
                    }
                """))
                .andExpect(status().isBadRequest());

        // 1. CADASTRAR USUÁRIO COM CONSENTIMENTO EXPLÍCITO LGPD (POST /auth/register)
        String jsonCadastro = """
            {
                "nome": "Ana Teste Automatizado",
                "email": "ana.auto@teste.com",
                "senha": "senhaSegura123",
                "aceitouTermos": true
            }
        """;

        mockMvc.perform(post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonCadastro))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.mensagem").exists());

        // 2. FAZER LOGIN E CAPTURAR O TOKEN JWT (POST /auth/login)
        String jsonLogin = """
            {
                "email": "ana.auto@teste.com",
                "senha": "senhaSegura123"
            }
        """;

        MvcResult resultadoLogin = mockMvc.perform(post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonLogin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").exists())
                .andReturn();

        String token = extrairCampoJson(resultadoLogin, "token");
        String bearerToken = "Bearer " + token;

        // 2.1. VERIFICAR CATEGORIAS PADRÃO CRIADAS AUTOMATICAMENTE NO CADASTRO (GET /categorias)
        mockMvc.perform(get("/categorias")
                .header("Authorization", bearerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4));

        // 3. CRIAR CATEGORIA DE RECEITA E DE DESPESA (POST /categorias)
        MvcResult resCatReceita = mockMvc.perform(post("/categorias")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Salário",
                        "tipo": "RECEITA",
                        "descricao": "Renda mensal"
                    }
                """))
                .andExpect(status().isCreated())
                .andReturn();
        long categoriaReceitaId = Long.parseLong(extrairCampoJson(resCatReceita, "id"));

        MvcResult resCatDespesa = mockMvc.perform(post("/categorias")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Mercado",
                        "tipo": "DESPESA",
                        "descricao": "Compras do mês"
                    }
                """))
                .andExpect(status().isCreated())
                .andReturn();
        long categoriaDespesaId = Long.parseLong(extrairCampoJson(resCatDespesa, "id"));

        // 3.1. BLOQUEAR DUPLICIDADE DE CATEGORIA COM MESMO NOME E TIPO (409 Conflict)
        mockMvc.perform(post("/categorias")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Mercado",
                        "tipo": "DESPESA",
                        "descricao": "Tentativa duplicada"
                    }
                """))
                .andExpect(status().isConflict());

        // 4. CRIAR CONTA COM SALDO INICIAL DE R$ 1000.00 (POST /contas)
        MvcResult resConta = mockMvc.perform(post("/contas")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Conta Principal",
                        "tipo": "CONTA_DIGITAL",
                        "saldoInicial": 1000.00
                    }
                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.saldoAtual").value(1000.00))
                .andReturn();
        long contaId = Long.parseLong(extrairCampoJson(resConta, "id"));

        // 5. CADASTRAR RECEITA PAGA DE R$ 2500.00 (POST /lancamentos)
        mockMvc.perform(post("/lancamentos")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "descricao": "Salário Recebido",
                        "valor": 2500.00,
                        "tipo": "RECEITA",
                        "data": "2026-11-10",
                        "status": "PAGO",
                        "categoriaId": %d,
                        "contaId": %d
                    }
                """.formatted(categoriaReceitaId, contaId)))
                .andExpect(status().isCreated());

        // 6. CADASTRAR DESPESA PAGA DE R$ 300.00 (POST /lancamentos)
        mockMvc.perform(post("/lancamentos")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "descricao": "Supermercado",
                        "valor": 300.00,
                        "tipo": "DESPESA",
                        "data": "2026-11-12",
                        "status": "PAGO",
                        "categoriaId": %d,
                        "contaId": %d
                    }
                """.formatted(categoriaDespesaId, contaId)))
                .andExpect(status().isCreated());

        // 6.1. CADASTRAR DESPESA PENDENTE DE R$ 150.00 (Não deve afetar saldoTotal, mas deve aparecer em despesasPendentes)
        mockMvc.perform(post("/lancamentos")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "descricao": "Conta de Internet",
                        "valor": 150.00,
                        "tipo": "DESPESA",
                        "data": "2026-11-14",
                        "dataVencimento": "2026-11-25",
                        "status": "PENDENTE",
                        "categoriaId": %d,
                        "contaId": %d
                    }
                """.formatted(categoriaDespesaId, contaId)))
                .andExpect(status().isCreated());

        // 7. TESTAR REGRA DE NEGÓCIO RN03: Tentar criar DESPESA usando categoria de RECEITA (Deve dar 400 Bad Request!)
        mockMvc.perform(post("/lancamentos")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "descricao": "Erro Proposital",
                        "valor": 100.00,
                        "tipo": "DESPESA",
                        "data": "2026-11-12",
                        "status": "PAGO",
                        "categoriaId": %d,
                        "contaId": %d
                    }
                """.formatted(categoriaReceitaId, contaId)))
                .andExpect(status().isBadRequest());

        // 7.1. TESTAR PROTEÇÃO RN03 NA EDIÇÃO DE CATEGORIA: Impedir troca de RECEITA para DESPESA se já houver lançamentos (409 Conflict)
        mockMvc.perform(put("/categorias/" + categoriaReceitaId)
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Salário Alterado Indevidamente",
                        "tipo": "DESPESA",
                        "descricao": "Tentativa de inverter tipo"
                    }
                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.mensagem").exists());

        // Mas permitir editar nome/descrição mantendo o mesmo tipo RECEITA (200 OK)
        mockMvc.perform(put("/categorias/" + categoriaReceitaId)
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Salário",
                        "tipo": "RECEITA",
                        "descricao": "Renda mensal principal"
                    }
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tipo").value("RECEITA"));

        // 8. VERIFICAR SE O SALDO DA CONTA ATUALIZOU PARA R$ 3200.00 (1000 + 2500 - 300, ignorando os 150 pendentes)
        mockMvc.perform(get("/contas/" + contaId)
                .header("Authorization", bearerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.saldoInicial").value(1000.00))
                .andExpect(jsonPath("$.saldoAtual").value(3200.00));

        // 9. TESTAR PROTEÇÃO DE EXCLUSÃO RN06: Tentar deletar conta com lançamentos (Deve dar 409 Conflict!)
        mockMvc.perform(delete("/contas/" + contaId)
                .header("Authorization", bearerToken))
                .andExpect(status().isConflict());

        // 9.1. TESTAR INATIVAÇÃO E REATIVAÇÃO DE CONTA: Inativar bloqueia novos lançamentos e zera saldo ativo no Dashboard
        mockMvc.perform(put("/contas/" + contaId)
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Conta Principal",
                        "tipo": "CONTA_DIGITAL",
                        "saldoInicial": 1000.00,
                        "ativa": false
                    }
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ativa").value(false));

        mockMvc.perform(post("/lancamentos")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "descricao": "Tentativa em Conta Inativa",
                        "valor": 50.00,
                        "tipo": "DESPESA",
                        "data": "2026-11-15",
                        "status": "PAGO",
                        "categoriaId": %d,
                        "contaId": %d
                    }
                """.formatted(categoriaDespesaId, contaId)))
                .andExpect(status().isBadRequest());

        // Reativar conta para prosseguir com os testes do Dashboard
        mockMvc.perform(put("/contas/" + contaId)
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Conta Principal",
                        "tipo": "CONTA_DIGITAL",
                        "saldoInicial": 1000.00,
                        "ativa": true
                    }
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ativa").value(true));

        // 10. TESTAR DASHBOARD GERAL (GET /dashboard)
        mockMvc.perform(get("/dashboard")
                .param("dataInicio", "2026-11-01")
                .param("dataFim", "2026-11-30")
                .header("Authorization", bearerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.saldoTotal").value(3200.00))
                .andExpect(jsonPath("$.receitasPeriodo").value(2500.00))
                .andExpect(jsonPath("$.despesasPeriodo").value(300.00))
                .andExpect(jsonPath("$.resultadoFinanceiro").value(2200.00))
                .andExpect(jsonPath("$.despesasPendentes").value(150.00))
                .andExpect(jsonPath("$.despesasPorCategoria[0].categoriaNome").value("Mercado"))
                .andExpect(jsonPath("$.despesasPorCategoria[0].total").value(300.00))
                .andExpect(jsonPath("$.ultimasMovimentacoes.length()").value(3));

        // 11. TESTAR DASHBOARD POR CATEGORIAS (GET /dashboard/categorias)
        mockMvc.perform(get("/dashboard/categorias")
                .param("dataInicio", "2026-11-01")
                .param("dataFim", "2026-11-30")
                .header("Authorization", bearerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].categoriaNome").value("Mercado"))
                .andExpect(jsonPath("$[0].total").value(300.00));

        // 12. TESTAR DASHBOARD MENSAL (GET /dashboard/mensal?ano=2026&mes=11)
        mockMvc.perform(get("/dashboard/mensal")
                .param("ano", "2026")
                .param("mes", "11")
                .header("Authorization", bearerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.saldoTotal").value(3200.00))
                .andExpect(jsonPath("$.resultadoFinanceiro").value(2200.00));

        // 12.0. TESTAR COERÊNCIA TEMPORAL DO DASHBOARD (Jan/2020 não pode trazer lançamentos nem receitas futuras de Nov/2026)
        mockMvc.perform(get("/dashboard/mensal")
                .param("ano", "2020")
                .param("mes", "1")
                .header("Authorization", bearerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.saldoTotal").value(1000.00))
                .andExpect(jsonPath("$.ultimasMovimentacoes.length()").value(0));

        // 12.1. TESTAR CÓDIGOS HTTP 4XX CORRETOS (404 Rota Inexistente, 405 Método Inválido, 400 Tipo Inválido)
        mockMvc.perform(get("/rota-inexistente-teste")
                .header("Authorization", bearerToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.mensagem").exists());

        mockMvc.perform(delete("/dashboard")
                .header("Authorization", bearerToken))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.mensagem").exists());

        mockMvc.perform(get("/dashboard/mensal")
                .param("ano", "abc")
                .header("Authorization", bearerToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.mensagem").exists());

        // 12.2. TESTAR VALORES-LIMITE (Ano extremo, Overflow Decimal > 13 dígitos e E-mail > 150 caracteres -> 400 Bad Request, nunca 500)
        mockMvc.perform(get("/dashboard/mensal")
                .param("ano", "1000000000")
                .param("mes", "1")
                .header("Authorization", bearerToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.mensagem").exists());

        mockMvc.perform(post("/contas")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Conta Overflow",
                        "tipo": "CARTEIRA",
                        "saldoInicial": 9999999999999999.99
                    }
                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.saldoInicial").exists());

        String emailMuitoLongo = "a".repeat(60) + "@" + "b".repeat(45) + "." + "c".repeat(45) + ".com";
        mockMvc.perform(post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Teste Email Longo",
                        "email": "%s",
                        "senha": "senhaSegura123",
                        "aceitouTermos": true
                    }
                """.formatted(emailMuitoLongo)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.email").exists());

        mockMvc.perform(put("/categorias/abc")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Teste",
                        "tipo": "DESPESA"
                    }
                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.mensagem").exists());

		// 13. CRIAR META FINANCEIRA COM 40% DE PROGRESSO (POST /metas)
        MvcResult resMeta = mockMvc.perform(post("/metas")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Reserva de Emergência",
                        "valorObjetivo": 5000.00,
                        "valorAtual": 2000.00,
                        "dataLimite": "2027-12-31"
                    }
                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.percentualConcluido").value(40.00))
                .andExpect(jsonPath("$.status").value("EM_ANDAMENTO"))
                .andReturn();
        long metaId = Long.parseLong(extrairCampoJson(resMeta, "id"));

        // 14. LISTAR METAS E BUSCAR POR ID (GET /metas e GET /metas/{id})
        mockMvc.perform(get("/metas")
                .header("Authorization", bearerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].nome").value("Reserva de Emergência"));

        mockMvc.perform(get("/metas/" + metaId)
                .header("Authorization", bearerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(metaId))
                .andExpect(jsonPath("$.valorAtual").value(2000.00));

        // 15. ATUALIZAR META ATINGINDO 100% E VERIFICAR CONCLUSÃO AUTOMÁTICA (PUT /metas/{id})
        mockMvc.perform(put("/metas/" + metaId)
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Reserva de Emergência",
                        "valorObjetivo": 5000.00,
                        "valorAtual": 5000.00,
                        "dataLimite": "2027-12-31"
                    }
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.percentualConcluido").value(100.00))
                .andExpect(jsonPath("$.status").value("CONCLUIDA"));

        // 16. TESTAR VALIDAÇÃO DE ERRO EM METAS: Valor objetivo zero e Data Limite no passado devem dar 400 Bad Request
        mockMvc.perform(post("/metas")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Meta Inválida",
                        "valorObjetivo": 0.00,
                        "valorAtual": 0.00,
                        "dataLimite": "2027-12-31"
                    }
                """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/metas")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Meta No Passado",
                        "valorObjetivo": 1000.00,
                        "valorAtual": 100.00,
                        "dataLimite": "1999-01-01"
                    }
                """))
                .andExpect(status().isBadRequest());

        // 17. EXCLUIR META (DELETE /metas/{id}) E CONFIRMAR QUE NÃO EXISTE MAIS (404 Not Found)
        mockMvc.perform(delete("/metas/" + metaId)
                .header("Authorization", bearerToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/metas/" + metaId)
                .header("Authorization", bearerToken))
                .andExpect(status().isNotFound());

		// 18. TESTAR PERFIL DO USUÁRIO (GET /usuarios/me e PUT /usuarios/me) + PROTEÇÃO DE SENHA LGPD
        mockMvc.perform(get("/usuarios/me")
                .header("Authorization", bearerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("ana.auto@teste.com"))
                .andExpect(jsonPath("$.dataCadastro").exists())
                .andExpect(jsonPath("$.dataAceiteTermos").exists())
                .andExpect(jsonPath("$.senha").doesNotExist()); // Garante que o hash da senha jamais vaza no JSON!

        // 18.1. Tentar atualizar perfil com senhaAtual incorreta deve bloquear com 400 Bad Request
        mockMvc.perform(put("/usuarios/me")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Tentativa Sem Senha Correta",
                        "email": "ana.auto@teste.com",
                        "senhaAtual": "senhaErrada999"
                    }
                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.mensagem").exists());

        // 18.2. Atualizar apenas o nome sem precisar trocar a senha (novaSenha omitida)
        mockMvc.perform(put("/usuarios/me")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Ana Atualizada LGPD",
                        "email": "ana.auto@teste.com",
                        "senhaAtual": "senhaSegura123"
                    }
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nome").value("Ana Atualizada LGPD"))
                .andExpect(jsonPath("$.dataAceiteTermos").exists());

        // 18.3. Impedir reutilização da mesma senha atual ao informar novaSenha
        mockMvc.perform(put("/usuarios/me")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Ana Atualizada LGPD",
                        "email": "ana.auto@teste.com",
                        "senhaAtual": "senhaSegura123",
                        "novaSenha": "senhaSegura123"
                    }
                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.mensagem").exists());

        // 18.4. Alterar o próprio e-mail deve emitir um novo token JWT válido sem derrubar a sessão do titular
        MvcResult resultadoTrocaEmail = mockMvc.perform(put("/usuarios/me")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Ana Atualizada LGPD",
                        "email": "ana.novo@teste.com",
                        "senhaAtual": "senhaSegura123"
                    }
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("ana.novo@teste.com"))
                .andExpect(jsonPath("$.token").exists())
                .andReturn();

        String bearerAntigo = bearerToken;
        bearerToken = "Bearer " + extrairCampoJson(resultadoTrocaEmail, "token");

        // O token antigo (com o e-mail anterior) deixa de ser aceito
        mockMvc.perform(get("/usuarios/me")
                .header("Authorization", bearerAntigo))
                .andExpect(status().isUnauthorized());

        // O novo token mantém o usuário autenticado normalmente
        mockMvc.perform(get("/usuarios/me")
                .header("Authorization", bearerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("ana.novo@teste.com"));

        // 19. TESTAR LGPD (Art. 8º): Recusar os termos de uso no cadastro deve bloquear com 400 Bad Request
        mockMvc.perform(post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Usuario Sem Consentimento",
                        "email": "sem.lgpd@teste.com",
                        "senha": "senhaSegura123",
                        "aceitouTermos": false
                    }
                """))
                .andExpect(status().isBadRequest());

        // 20. CRIAR UMA NOVA META ATIVA PARA TESTAR PORTABILIDADE E EXCLUSÃO EM CASCATA COM DADOS EM TODAS AS 4 TABELAS
        mockMvc.perform(post("/metas")
                .header("Authorization", bearerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Viagem de Férias",
                        "valorObjetivo": 3000.00,
                        "valorAtual": 1500.00,
                        "dataLimite": "2027-06-30"
                    }
                """))
                .andExpect(status().isCreated());

        // 21. TESTAR LGPD (Art. 18, V - Portabilidade): Exportar todos os dados do titular (GET /usuarios/me/exportar)
        mockMvc.perform(get("/usuarios/me/exportar")
                .header("Authorization", bearerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nomeTitular").value("Ana Atualizada LGPD"))
                .andExpect(jsonPath("$.emailTitular").value("ana.novo@teste.com"))
                .andExpect(jsonPath("$.dataAceiteTermosLgpd").exists())
                .andExpect(jsonPath("$.categorias.length()").value(6))
                .andExpect(jsonPath("$.contas.length()").value(1))
                .andExpect(jsonPath("$.lancamentos.length()").value(3))
                .andExpect(jsonPath("$.metasFinanceiras.length()").value(1));

       // 22. TESTAR LGPD (Art. 18, VI - Direito ao Esquecimento): Excluir conta com Metas, Lançamentos, Contas e Categorias ativas!
        mockMvc.perform(delete("/usuarios/me")
                .header("Authorization", bearerToken))
                .andExpect(status().isNoContent());

        // 22.1. Confirmar que o token antigo é recusado imediatamente (401 Unauthorized)
        mockMvc.perform(get("/usuarios/me")
                .header("Authorization", bearerToken))
                .andExpect(status().isUnauthorized());

        // 22.2. Confirmar que o usuário foi realmente eliminado do bancSo tentando fazer login (Deve dar 401 Unauthorized)
        mockMvc.perform(post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "email": "ana.novo@teste.com",
                        "senha": "senhaSegura123"
                    }
                """))
                .andExpect(status().isUnauthorized());

        // 23. TESTAR SEGURANÇA CONTRA FORÇA BRUTA: 5 erros seguidos devem bloquear a 6ª tentativa com 429 Too Many Requests
        String jsonTentativaInvasao = """
            {
                "email": "alvo.ataque@teste.com",
                "senha": "senhaErrada123"
            }
        """;

        for (int i = 1; i <= 5; i++) {
            mockMvc.perform(post("/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(jsonTentativaInvasao))
                    .andExpect(status().isUnauthorized());
        }

        // Na 6ª tentativa do mesmo IP, o sistema deve bloquear o ataque retornando 429 Too Many Requests!
        mockMvc.perform(post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonTentativaInvasao))
                .andExpect(status().isTooManyRequests());

        // 23.1. ANTI-LOCKOUT DoS: Outro IP legítimo NÃO pode ficar bloqueado pelo ataque do IP invasor (retorna 401 normal em JSON, não 429)
        mockMvc.perform(post("/auth/login")
                .with(req -> {
                    req.setRemoteAddr("10.20.30.40");
                    return req;
                })
                .accept(MediaType.APPLICATION_JSON)
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonTentativaInvasao))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.mensagem").exists());

        // 24. TESTAR BLINDAGEM CONTRA JSON MALFORMADO (OWASP / LGPD Art. 46): Deve retornar 400 com mensagem limpa
        mockMvc.perform(post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{ json_quebrado_ataque: "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.mensagem").exists());

        // 25. TESTAR POLÍTICA DE SENHA FORTE (12+ caracteres, letras, números e sem espaços):
        mockMvc.perform(post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Usuario Senha Fraca",
                        "email": "fraca@teste.com",
                        "senha": "apenasletras",
                        "aceitouTermos": true
                    }
                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.senha").exists());

        mockMvc.perform(post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Usuario Senha Com Espacos",
                        "email": "espacos@teste.com",
                        "senha": "          a1",
                        "aceitouTermos": true
                    }
                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.senha").exists());

        mockMvc.perform(post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                        "nome": "Usuario Senha Curta",
                        "email": "curta@teste.com",
                        "senha": "Curta123",
                        "aceitouTermos": true
                    }
                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.senha").exists());

        // 26. TESTAR DOCUMENTAÇÃO SWAGGER / OPENAPI: Garantir que o JSON da especificação e a interface estão acessíveis
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("API de Controle Financeiro Pessoal (Conformidade LGPD)"));

        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk());
    }

    // Extrai qualquer campo (texto ou número) do JSON retornado usando Java puro
    private String extrairCampoJson(MvcResult resultado, String campo) throws Exception {
        String json = resultado.getResponse().getContentAsString();
        Pattern padrao = Pattern.compile("\"" + campo + "\"\\s*:\\s*\"?([^,\"}]+)\"?");
        Matcher matcher = padrao.matcher(json);
        if (matcher.find()) {
            return matcher.group(1);
        }
        throw new IllegalArgumentException("Campo '" + campo + "' não encontrado no JSON: " + json);
    }

	
}