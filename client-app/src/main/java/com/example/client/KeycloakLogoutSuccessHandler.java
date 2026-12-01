package com.example.client;

import java.io.IOException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * アプリのログアウト後に、Keycloak 側のログインセッションも終了させる（OIDC RP-Initiated Logout）。
 *
 * <p>通常は Spring Security の OidcClientInitiatedLogoutSuccessHandler を使い、ID トークンを
 * id_token_hint として送る。このサンプルは ID トークンを破棄しているので、代わりに client_id を送る。
 * id_token_hint が無い場合、Keycloak はログアウトしてよいかの確認画面を表示する。
 */
public class KeycloakLogoutSuccessHandler implements LogoutSuccessHandler {

    private final ClientRegistrationRepository clientRegistrationRepository;

    private final String registrationId;

    public KeycloakLogoutSuccessHandler(ClientRegistrationRepository clientRegistrationRepository,
            String registrationId) {
        this.clientRegistrationRepository = clientRegistrationRepository;
        this.registrationId = registrationId;
    }

    @Override
    public void onLogoutSuccess(HttpServletRequest request, HttpServletResponse response,
            Authentication authentication) throws IOException {
        ClientRegistration registration = clientRegistrationRepository.findByRegistrationId(registrationId);
        // Discovery で取得した end_session_endpoint
        Object endSessionEndpoint = registration.getProviderDetails()
            .getConfigurationMetadata().get("end_session_endpoint");
        String home = ServletUriComponentsBuilder.fromContextPath(request).path("/").toUriString();
        if (endSessionEndpoint == null) {
            response.sendRedirect(home);
            return;
        }
        String logoutUrl = UriComponentsBuilder.fromUriString(endSessionEndpoint.toString())
            .queryParam("client_id", registration.getClientId())
            .queryParam("post_logout_redirect_uri", home)
            .encode()
            .toUriString();
        response.sendRedirect(logoutUrl);
    }
}
