package com.example.client;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.web.SecurityFilterChain;

/**
 * OIDC ログインの設定。
 *
 * <p>流れ:
 * <ol>
 *   <li>「Keycloak でログイン」→ /oauth2/authorization/keycloak（Spring Security のフィルターが処理）</li>
 *   <li>Keycloak の認可エンドポイントへリダイレクト（response_type=code, state, nonce, PKCE）</li>
 *   <li>ログイン後、Keycloak が /login/oauth2/code/keycloak?code=... へリダイレクト</li>
 *   <li>Spring Security が code をトークンに交換し、ID トークンを検証してログイン完了</li>
 *   <li>TokenDiscardingAuthenticationSuccessHandler がトークンをすべて破棄</li>
 * </ol>
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final String REGISTRATION_ID = "keycloak";

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
            ClientRegistrationRepository clientRegistrationRepository,
            OAuth2AuthorizedClientRepository authorizedClientRepository) throws Exception {
        http
            .authorizeHttpRequests(authz -> authz
                .requestMatchers("/", "/error", "/css/**").permitAll()
                .anyRequest().authenticated())
            .oauth2Login(oauth2 -> oauth2
                .authorizationEndpoint(endpoint -> endpoint
                    .authorizationRequestResolver(pkceResolver(clientRegistrationRepository)))
                .successHandler(new TokenDiscardingAuthenticationSuccessHandler(authorizedClientRepository)))
            .logout(logout -> logout
                .logoutSuccessHandler(new KeycloakLogoutSuccessHandler(clientRegistrationRepository, REGISTRATION_ID)));
        return http.build();
    }

    /**
     * 機密クライアント（client_secret あり）でも PKCE（code_challenge / code_verifier）を付与する。
     * 認可コード横取り攻撃への対策で、OAuth 2.1 / Security BCP では全クライアントに推奨されている。
     */
    private DefaultOAuth2AuthorizationRequestResolver pkceResolver(ClientRegistrationRepository repo) {
        DefaultOAuth2AuthorizationRequestResolver resolver = new DefaultOAuth2AuthorizationRequestResolver(
            repo, OAuth2AuthorizationRequestRedirectFilter.DEFAULT_AUTHORIZATION_REQUEST_BASE_URI);
        resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
        return resolver;
    }
}
