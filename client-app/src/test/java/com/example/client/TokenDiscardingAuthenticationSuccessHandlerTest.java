package com.example.client;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.AuthenticatedPrincipalOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUserAuthority;
import org.springframework.security.oauth2.core.user.OAuth2UserAuthority;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Keycloak を起動せずに、ログイン成功後にトークンが破棄されることを確認する。
 */
class TokenDiscardingAuthenticationSuccessHandlerTest {

    private final ClientRegistration registration = ClientRegistration.withRegistrationId("keycloak")
        .clientId("web-client")
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
        .authorizationUri("http://localhost:8180/auth")
        .tokenUri("http://localhost:8180/token")
        .build();

    // アプリと同じ構成（Spring Boot のデフォルト）の保存先
    private final AuthenticatedPrincipalOAuth2AuthorizedClientRepository authorizedClientRepository =
        new AuthenticatedPrincipalOAuth2AuthorizedClientRepository(
            new InMemoryOAuth2AuthorizedClientService(new InMemoryClientRegistrationRepository(registration)));

    @Test
    void discardsIdTokenAccessTokenAndRefreshToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        // ログイン直後の状態を再現：OidcUser（ID トークン入り）と、保存済みのアクセス/リフレッシュトークン
        Instant now = Instant.now();
        OidcIdToken idToken = new OidcIdToken("id-token-value", now, now.plusSeconds(300),
            Map.of("sub", "123", "preferred_username", "alice", "email", "alice@example.com", "nonce", "n"));
        OidcUser oidcUser = new DefaultOidcUser(List.of(new OidcUserAuthority(idToken, null)), idToken, "preferred_username");
        List<GrantedAuthority> authorities = List.of(new OidcUserAuthority(idToken, null), new SimpleGrantedAuthority("SCOPE_openid"));
        OAuth2AuthenticationToken login = new OAuth2AuthenticationToken(oidcUser, authorities, "keycloak");
        authorizedClientRepository.saveAuthorizedClient(new OAuth2AuthorizedClient(registration, "alice",
                new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "access-token-value", now, now.plusSeconds(300)),
                new OAuth2RefreshToken("refresh-token-value", now)),
            login, request, response);

        new TokenDiscardingAuthenticationSuccessHandler(authorizedClientRepository)
            .onAuthenticationSuccess(request, response, login);

        // アクセストークン・リフレッシュトークンが残っていない
        OAuth2AuthorizedClient remaining = authorizedClientRepository.loadAuthorizedClient("keycloak", login, request);
        assertThat(remaining).isNull();

        // セッションの認証情報に ID トークンが残っていない
        SecurityContext context = (SecurityContext) request.getSession()
            .getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        Authentication saved = context.getAuthentication();
        assertThat(saved.getPrincipal()).isNotInstanceOf(OidcUser.class);
        assertThat(saved.getAuthorities()).noneMatch(a -> a instanceof OAuth2UserAuthority);
        assertThat(saved.getAuthorities()).extracting(GrantedAuthority::getAuthority)
            .contains("OIDC_USER", "SCOPE_openid");

        // 画面表示用のクレームだけは残る（nonce などは残さない）
        OAuth2AuthenticationToken token = (OAuth2AuthenticationToken) saved;
        assertThat(token.getName()).isEqualTo("alice");
        assertThat(token.getPrincipal().getAttributes())
            .containsOnlyKeys("sub", "preferred_username", "email");

        // ログイン完了後のリダイレクト
        assertThat(response.getRedirectedUrl()).isEqualTo("/");
    }
}
