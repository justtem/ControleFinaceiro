package com.Projeto.Financeiro.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.Projeto.Financeiro.dto.AtualizarPerfilRequest;
import com.Projeto.Financeiro.model.Categoria;
import com.Projeto.Financeiro.model.Role;
import com.Projeto.Financeiro.model.TipoCategoria;
import com.Projeto.Financeiro.model.Usuario;
import com.Projeto.Financeiro.repository.CategoriaRepository;
import com.Projeto.Financeiro.repository.ContaRepository;
import com.Projeto.Financeiro.repository.LancamentoRepository;
import com.Projeto.Financeiro.repository.MetaFinanceiraRepository;
import com.Projeto.Financeiro.repository.UsuarioRepository;

@Service
@Transactional
public class UsuarioService {

    private static final int MAX_TENTATIVAS_FALHAS = 5;
    private static final int MINUTOS_BLOQUEIO = 15;
    private static final int MAX_CHAVES_RATE_LIMIT = 10_000;

    private record TentativaLoginInfo(int falhas, LocalDateTime ultimaFalha, LocalDateTime bloqueadoAte) {}

    private final Map<String, TentativaLoginInfo> controleTentativasLogin = new ConcurrentHashMap<>();

    private final UsuarioRepository usuarioRepository;
    private final PasswordEncoder passwordEncoder;
    private final MetaFinanceiraRepository metaFinanceiraRepository;
    private final LancamentoRepository lancamentoRepository;
    private final ContaRepository contaRepository;
    private final CategoriaRepository categoriaRepository;

    public UsuarioService(
            UsuarioRepository usuarioRepository,
            PasswordEncoder passwordEncoder,
            MetaFinanceiraRepository metaFinanceiraRepository,
            LancamentoRepository lancamentoRepository,
            ContaRepository contaRepository,
            CategoriaRepository categoriaRepository) {

        this.usuarioRepository = usuarioRepository;
        this.passwordEncoder = passwordEncoder;
        this.metaFinanceiraRepository = metaFinanceiraRepository;
        this.lancamentoRepository = lancamentoRepository;
        this.contaRepository = contaRepository;
        this.categoriaRepository = categoriaRepository;
    }

    public Usuario cadastrar(Usuario usuario) {

        if (usuarioRepository.existsByEmail(usuario.getEmail())) {
            throw new IllegalArgumentException(
                "Este e-mail ja está cadastrado."
            );
        }

        usuario.setSenha(
            passwordEncoder.encode(usuario.getSenha())
        );

        usuario.setRole(Role.USER);

        Usuario usuarioSalvo = usuarioRepository.save(usuario);
        criarCategoriasPadrao(usuarioSalvo);

        return usuarioSalvo;
    }

    private void criarCategoriasPadrao(Usuario usuario) {
        List<Categoria> categoriasPadrao = List.of(
            new Categoria("Alimentação", TipoCategoria.DESPESA, "Supermercado, restaurantes e refeições", usuario),
            new Categoria("Lazer", TipoCategoria.DESPESA, "Entretenimento, passeios e assinaturas", usuario),
            new Categoria("Contas", TipoCategoria.DESPESA, "Moradia, energia, água e serviços fixos", usuario),
            new Categoria("Transporte", TipoCategoria.DESPESA, "Combustível, transporte público e deslocamentos", usuario)
        );

        categoriaRepository.saveAll(categoriasPadrao);
    }

    @Transactional(readOnly = true)
    public Optional<Usuario> buscarPorEmail(String email) {
        return usuarioRepository.findByEmail(email);
    }

    @Transactional(readOnly = true)
    public Optional<Usuario> autenticar(String email, String senha) {
        return autenticar(email, senha, "desconhecido");
    }

    @Transactional(readOnly = true)
    public Optional<Usuario> autenticar(String email, String senha, String ipOrigem) {
        String chaveRateLimit = gerarChaveRateLimit(email, ipOrigem);

        // 1. Verifica se o par IP + E-mail está temporariamente bloqueado por força bruta
        verificarBloqueioForcaBruta(chaveRateLimit);

        Optional<Usuario> usuarioEncontrado =
                usuarioRepository.findByEmail(email);

        if (usuarioEncontrado.isEmpty()) {
            registrarFalhaLogin(chaveRateLimit);
            return Optional.empty();
        }

        Usuario usuario = usuarioEncontrado.get();

        if (!passwordEncoder.matches(senha, usuario.getSenha())) {
            registrarFalhaLogin(chaveRateLimit);
            return Optional.empty();
        }

        // Login com sucesso: limpa o histórico de falhas deste IP + E-mail
        limparFalhasLogin(chaveRateLimit);

        return Optional.of(usuario);
    }

    private String gerarChaveRateLimit(String email, String ipOrigem) {
        String ip = (ipOrigem == null || ipOrigem.isBlank()) ? "desconhecido" : ipOrigem.trim();
        String emailNormalizado = (email == null) ? "" : email.toLowerCase().trim();
        return ip + "|" + emailNormalizado;
    }

    private void verificarBloqueioForcaBruta(String chaveRateLimit) {
        TentativaLoginInfo info = controleTentativasLogin.get(chaveRateLimit);
        if (info != null && info.bloqueadoAte() != null) {
            if (LocalDateTime.now().isBefore(info.bloqueadoAte())) {
                throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Muitas tentativas de login falhas. Acesso temporariamente protegido por 15 minutos."
                );
            } else {
                // Tempo de bloqueio já expirou: libera a entrada
                controleTentativasLogin.remove(chaveRateLimit);
            }
        }
    }

    private void registrarFalhaLogin(String chaveRateLimit) {
        LocalDateTime agora = LocalDateTime.now();
        limparRegistrosExpiradosSeNecessario(agora);

        controleTentativasLogin.compute(chaveRateLimit, (chave, infoAtual) -> {
            int novasFalhas = 1;
            if (infoAtual != null
                    && infoAtual.ultimaFalha() != null
                    && agora.isBefore(infoAtual.ultimaFalha().plusMinutes(MINUTOS_BLOQUEIO))) {
                novasFalhas = infoAtual.falhas() + 1;
            }

            LocalDateTime bloqueio = (novasFalhas >= MAX_TENTATIVAS_FALHAS)
                    ? agora.plusMinutes(MINUTOS_BLOQUEIO)
                    : null;

            return new TentativaLoginInfo(novasFalhas, agora, bloqueio);
        });
    }

    private void limparRegistrosExpiradosSeNecessario(LocalDateTime agora) {
        if (controleTentativasLogin.size() < MAX_CHAVES_RATE_LIMIT) {
            return;
        }

        controleTentativasLogin.entrySet().removeIf(entry -> {
            TentativaLoginInfo info = entry.getValue();
            LocalDateTime referenciaExpiracao = (info.bloqueadoAte() != null)
                    ? info.bloqueadoAte()
                    : info.ultimaFalha().plusMinutes(MINUTOS_BLOQUEIO);
            return agora.isAfter(referenciaExpiracao);
        });

        // Se ainda atingir o teto após limpar expirados, remove entradas sem bloqueio ativo para evitar OutOfMemory
        if (controleTentativasLogin.size() >= MAX_CHAVES_RATE_LIMIT) {
            controleTentativasLogin.entrySet().removeIf(entry -> entry.getValue().bloqueadoAte() == null);
        }
    }

    private void limparFalhasLogin(String chaveRateLimit) {
        controleTentativasLogin.remove(chaveRateLimit);
    }

    public Usuario atualizar(Usuario usuarioAutenticado, AtualizarPerfilRequest dados) {

        if (!passwordEncoder.matches(dados.senhaAtual(), usuarioAutenticado.getSenha())) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "A senha atual informada está incorreta."
            );
        }

        if (!usuarioAutenticado.getEmail().equalsIgnoreCase(dados.email())
                && usuarioRepository.existsByEmail(dados.email())) {

            throw new IllegalArgumentException(
                "Este e-mail já está cadastrado por outro usuário."
            );
        }

        if (dados.novaSenha() != null && !dados.novaSenha().isEmpty()) {
            if (dados.novaSenha().isBlank()
                    || dados.novaSenha().length() < 12
                    || !dados.novaSenha().matches("^(?=.*[A-Za-z])(?=.*\\d)\\S+$")) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A nova senha deve ter entre 12 e 100 caracteres, contendo letras, números e sem espaços."
                );
            }

            if (passwordEncoder.matches(dados.novaSenha(), usuarioAutenticado.getSenha())) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A nova senha não pode ser igual à senha atual."
                );
            }

            usuarioAutenticado.setSenha(passwordEncoder.encode(dados.novaSenha()));
        }

        usuarioAutenticado.setNome(dados.nome());
        usuarioAutenticado.setEmail(dados.email());

        return usuarioRepository.save(usuarioAutenticado);
    }

    // LGPD (Art. 18, VI - Direito à Eliminação): Remove todos os dados vinculados e a conta do titular
    public void excluirContaCompleta(long usuarioId) {
        metaFinanceiraRepository.deleteAllByUsuario_Id(usuarioId);
        lancamentoRepository.deleteAllByUsuario_Id(usuarioId);
        contaRepository.deleteAllByUsuario_Id(usuarioId);
        categoriaRepository.deleteAllByUsuario_Id(usuarioId);
        usuarioRepository.deleteById(usuarioId);

        // Garante a execução imediata dos DELETEs no banco e encerra o contexto de autenticação atual
        usuarioRepository.flush();
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }
}