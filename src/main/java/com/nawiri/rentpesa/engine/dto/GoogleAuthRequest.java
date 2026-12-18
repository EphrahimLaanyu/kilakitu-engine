package com.nawiri.rentpesa.engine.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@ToString(exclude = {"idToken", "credential"})
public class GoogleAuthRequest {

    @JsonAlias({"id_token"})
    private String idToken;

    private String credential;

    public String resolvedToken() {
        if (idToken != null && !idToken.isBlank()) {
            return idToken.trim();
        }
        if (credential != null && !credential.isBlank()) {
            return credential.trim();
        }
        return null;
    }
}
