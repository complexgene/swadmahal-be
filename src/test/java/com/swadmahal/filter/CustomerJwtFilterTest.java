package com.swadmahal.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.swadmahal.service.CustomerJwtService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomerJwtFilterTest {

    private final CustomerJwtService jwtService = mock(CustomerJwtService.class);
    private final CustomerJwtFilter filter = new CustomerJwtFilter(jwtService, new ObjectMapper());

    @Test
    void rejectsRazorpayOrderWithoutLogin() throws Exception {
        MockHttpServletResponse resp = run(request("/payments/razorpay/order", null));
        assertEquals(401, resp.getStatus());
    }

    @Test
    void rejectsRazorpayOrderWithInvalidToken() throws Exception {
        when(jwtService.validateAndGetCustomerId("bad")).thenReturn(null);
        MockHttpServletResponse resp = run(request("/payments/razorpay/order", "bad"));
        assertEquals(401, resp.getStatus());
    }

    @Test
    void allowsRazorpayOrderForLoggedInCustomer() throws Exception {
        when(jwtService.validateAndGetCustomerId("good")).thenReturn(42L);
        MockHttpServletRequest req = request("/payments/razorpay/order", "good");
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(req, new MockHttpServletResponse(), chain);

        assertSame(req, chain.getRequest());
        assertEquals(42L, req.getAttribute(CustomerJwtFilter.ATTR_CUSTOMER_ID));
    }

    @Test
    void leavesPublicAndUnguardedPathsOpen() throws Exception {
        for (String path : new String[] {"/customer/device-token", "/orders", "/menu/items"}) {
            MockHttpServletRequest req = request(path, null);
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(req, new MockHttpServletResponse(), chain);
            assertSame(req, chain.getRequest(), path);
        }
    }

    private MockHttpServletResponse run(MockHttpServletRequest req) throws Exception {
        MockHttpServletResponse resp = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(req, resp, chain);
        assertNull(chain.getRequest());
        return resp;
    }

    private static MockHttpServletRequest request(String path, String token) {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/v1" + path);
        req.setContextPath("/v1");
        req.setServletPath(path);
        if (token != null) req.addHeader("Authorization", "Bearer " + token);
        return req;
    }
}
