package com.example.client;

import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2UserAuthority;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.context.DelegatingSecurityContextRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

/**
 * ログイン成功直後に、Keycloak から受け取ったトークンをすべて破棄するハンドラー。
 *
 * <p>このハンドラーが呼ばれる時点で、Spring Security は次の処理を済ませている。
 * <ol>
 *   <li>認可コードをトークン（ID / アクセス / リフレッシュ）に交換</li>
 *   <li>ID トークンの署名・iss・aud・exp・nonce を検証</li>
 *   <li>ログインユーザー（OidcUser）を作り、セッションに保存</li>
 *   <li>アクセストークンとリフレッシュトークンを OAuth2AuthorizedClient として保存</li>
 * </ol>
 * ここでは「ログインできたこと」だけを残し、トークンを手元に持たないようにする。
 */
public class TokenDiscardingAuthenticationSuccessHandler implements AuthenticationSuccessHandler {

    /** ID トークンのクレームのうち、画面表示用に残すもの（トークン本体は残さない） */
    private static final List<String> KEPT_CLAIMS = List.of("sub", "preferred_username", "name", "email");

    private static final String NAME_ATTRIBUTE = "preferred_username";

    private final OAuth2AuthorizedClientRepository authorizedClientRepository;

    private final SecurityContextHolderStrategy securityContextHolderStrategy =
        SecurityContextHolder.getContextHolderStrategy();

    // Spring Security のデフォルトと同じ保存先（リクエスト属性 + HTTP セッション）
    private final SecurityContextRepository securityContextRepository = new DelegatingSecurityContextRepository(
        new RequestAttributeSecurityContextRepository(), new HttpSessionSecurityContextRepository());

    // 破棄後は通常どおり「ログイン前にアクセスしようとしたページ」へリダイレクトする
    private final AuthenticationSuccessHandler delegate = new SavedRequestAwareAuthenticationSuccessHandler();

    public TokenDiscardingAuthenticationSuccessHandler(OAuth2AuthorizedClientRepository authorizedClientRepository) {
        this.authorizedClientRepository = authorizedClientRepository;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
            Authentication authentication) throws IOException, ServletException {
        OAuth2AuthenticationToken login = (OAuth2AuthenticationToken) authentication;

        // ① アクセストークン・リフレッシュトークンを破棄
        authorizedClientRepository.removeAuthorizedClient(
            login.getAuthorizedClientRegistrationId(), login, request, response);

        // ② ID トークンを破棄
        //    ログインユーザー（OidcUser）と権限（OidcUserAuthority）は ID トークンを内部に保持しているので、
        //    トークンを持たない DefaultOAuth2User と SimpleGrantedAuthority に置き換える
        Map<String, Object> attributes = new LinkedHashMap<>();
        for (String claim : KEPT_CLAIMS) {
            Object value = login.getPrincipal().getAttribute(claim);
            if (value != null) {
                attributes.put(claim, value);
            }
        }
        Collection<GrantedAuthority> authorities = login.getAuthorities().stream()
            .map(a -> a instanceof OAuth2UserAuthority ? new SimpleGrantedAuthority(a.getAuthority()) : a)
            .toList();
        OAuth2AuthenticationToken withoutTokens = new OAuth2AuthenticationToken(
            new DefaultOAuth2User(authorities, attributes, NAME_ATTRIBUTE),
            authorities, login.getAuthorizedClientRegistrationId());
        withoutTokens.setDetails(login.getDetails());

        // セッションに保存済みの認証情報を、トークンを含まないものに差し替える
        SecurityContext context = securityContextHolderStrategy.createEmptyContext();
        context.setAuthentication(withoutTokens);
        securityContextHolderStrategy.setContext(context);
        securityContextRepository.saveContext(context, request, response);

        delegate.onAuthenticationSuccess(request, response, withoutTokens);
    }
}
