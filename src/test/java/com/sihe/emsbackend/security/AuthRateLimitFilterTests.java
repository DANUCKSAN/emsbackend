package com.sihe.emsbackend.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class AuthRateLimitFilterTests {

    @Test
    void rejectsAuthenticationBurstsAfterConfiguredLimit() throws Exception {
        AuthRateLimitFilter filter = new AuthRateLimitFilter(true, 2, 60);

        assertThat(send(filter).getStatus()).isEqualTo(200);
        assertThat(send(filter).getStatus()).isEqualTo(200);

        MockHttpServletResponse rejected = send(filter);
        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getHeader("Retry-After")).isNotBlank();
        assertThat(rejected.getContentAsString()).contains("too_many_authentication_requests");
    }

    private MockHttpServletResponse send(AuthRateLimitFilter filter) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/login");
        request.setRemoteAddr("203.0.113.10");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }
}
