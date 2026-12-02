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
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUserAuthority;
import org.springframework.security.oauth2.core.user.OAuth2UserAuthority;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Keycloak を起動せずに、ログイン成功後にトークンが破棄され、UserInfo の応答が残ることを確認する。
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
    void discardsTokensAndKeepsUserInfoResponse() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        OidcUserInfo userInfo = new OidcUserInfo(Map.of(
            "sub", "123", "preferred_username", "alice", "email", "alice@example.com", "email_verified", true));
        OAuth2AuthenticationToken login = loginWithTokens(userInfo, request, response);

        new TokenDiscardingAuthenticationSuccessHandler(authorizedClientRepository)
            .onAuthenticationSuccess(request, response, login);

        assertTokensDiscarded(login, request);
        // UserInfo の応答がそのまま残る
        OAuth2AuthenticationToken saved = savedAuthentication(request);
        assertThat(saved.getName()).isEqualTo("alice");
        assertThat(saved.getPrincipal().getAttributes()).isEqualTo(userInfo.getClaims());
        assertThat(request.getSession().getAttribute(TokenDiscardingAuthenticationSuccessHandler.ATTRIBUTES_SOURCE))
            .isEqualTo("UserInfo エンドポイントの応答");
        // ログイン完了後のリダイレクト
        assertThat(response.getRedirectedUrl()).isEqualTo("/");
    }

    @Test
    void keepsSelectedIdTokenClaimsWhenUserInfoWasNotRetrieved() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        OAuth2AuthenticationToken login = loginWithTokens(null, request, response);

        new TokenDiscardingAuthenticationSuccessHandler(authorizedClientRepository)
            .onAuthenticationSuccess(request, response, login);

        assertTokensDiscarded(login, request);
        // 画面表示用のクレームだけが残る（nonce などは残さない）
        assertThat(savedAuthentication(request).getPrincipal().getAttributes())
            .containsOnlyKeys("sub", "preferred_username", "email");
    }

    /** ログイン直後の状態を再現：OidcUser（ID トークン入り）と、保存済みのアクセス/リフレッシュトークン */
    private OAuth2AuthenticationToken loginWithTokens(OidcUserInfo userInfo,
            MockHttpServletRequest request, MockHttpServletResponse response) {
        Instant now = Instant.now();
        OidcIdToken idToken = new OidcIdToken("id-token-value", now, now.plusSeconds(300),
            Map.of("sub", "123", "preferred_username", "alice", "email", "alice@example.com", "nonce", "n"));
        OidcUserAuthority authority = new OidcUserAuthority(idToken, userInfo);
        OidcUser oidcUser = new DefaultOidcUser(List.of(authority), idToken, userInfo, "preferred_username");
        OAuth2AuthenticationToken login = new OAuth2AuthenticationToken(oidcUser,
            List.of(authority, new SimpleGrantedAuthority("SCOPE_openid")), "keycloak");
        authorizedClientRepository.saveAuthorizedClient(new OAuth2AuthorizedClient(registration, "alice",
                new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "access-token-value", now, now.plusSeconds(300)),
                new OAuth2RefreshToken("refresh-token-value", now)),
            login, request, response);
        return login;
    }

    private void assertTokensDiscarded(OAuth2AuthenticationToken login, MockHttpServletRequest request) {
        // アクセストークン・リフレッシュトークンが残っていない
        OAuth2AuthorizedClient remaining = authorizedClientRepository.loadAuthorizedClient("keycloak", login, request);
        assertThat(remaining).isNull();
        // セッションの認証情報に ID トークンが残っていない
        Authentication saved = savedAuthentication(request);
        assertThat(saved.getPrincipal()).isNotInstanceOf(OidcUser.class);
        assertThat(saved.getAuthorities()).noneMatch(a -> a instanceof OAuth2UserAuthority);
        assertThat(saved.getAuthorities()).extracting(GrantedAuthority::getAuthority)
            .contains("OIDC_USER", "SCOPE_openid");
    }

    private OAuth2AuthenticationToken savedAuthentication(MockHttpServletRequest request) {
        SecurityContext context = (SecurityContext) request.getSession()
            .getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        return (OAuth2AuthenticationToken) context.getAuthentication();
    }
}
