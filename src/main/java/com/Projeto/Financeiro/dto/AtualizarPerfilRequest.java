package com.Projeto.Financeiro.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AtualizarPerfilRequest(

    @NotBlank(message = "O nome é obrigatório")
    @Size(max = 100, message = "O nome deve ter no máximo 100 caracteres")
    String nome,

    @NotBlank(message = "O e-mail é obrigatório")
    @Email(message = "Informe um e-mail válido")
    @Size(max = 150, message = "O e-mail deve ter no máximo 150 caracteres")
    String email,

    @NotBlank(message = "A senha atual é obrigatória para confirmar alterações")
    @Size(max = 100, message = "A senha atual deve ter no máximo 100 caracteres")
    String senhaAtual,

    @Size(max = 100, message = "A nova senha deve ter no máximo 100 caracteres")
    String novaSenha

) {}
