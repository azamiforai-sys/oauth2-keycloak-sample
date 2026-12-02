package com.example.client;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeController {

    private final OAuth2AuthorizedClientRepository authorizedClientRepository;

    public HomeController(OAuth2AuthorizedClientRepository authorizedClientRepository) {
        this.authorizedClientRepository = authorizedClientRepository;
    }

    @GetMapping("/")
    public String index(OAuth2AuthenticationToken authentication, HttpServletRequest request, Model model) {
        if (authentication != null) {
            model.addAttribute("user", authentication.getPrincipal());
            model.addAttribute("attributesSource",
                request.getSession().getAttribute(TokenDiscardingAuthenticationSuccessHandler.ATTRIBUTES_SOURCE));
            // トークンが本当に残っていないかを画面で確認できるようにする
            model.addAttribute("hasIdToken", authentication.getPrincipal() instanceof OidcUser);
            model.addAttribute("hasAccessToken", authorizedClientRepository.loadAuthorizedClient(
                authentication.getAuthorizedClientRegistrationId(), authentication, request) != null);
        }
        return "index";
    }
}
