package org.tornotron.echno_backend.enquiry;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Refuses an oversized enquiry before anything reads its body. A servlet filter, because a multipart
 * request is parsed before any handler interceptor runs.
 */
@Configuration(proxyBeanMethods = false)
public class EnquiryWebConfig {

    static final long MAX_BODY_BYTES = 16 * 1024;

    @Bean
    FilterRegistrationBean<OncePerRequestFilter> enquiryBodyLimit() {
        FilterRegistrationBean<OncePerRequestFilter> registration = new FilterRegistrationBean<>(
                new OncePerRequestFilter() {
                    @Override
                    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                                    FilterChain chain) throws ServletException, IOException {
                        long length = request.getContentLengthLong();
                        if ("POST".equals(request.getMethod()) && (length < 0 || length > MAX_BODY_BYTES)) {
                            response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
                            return;
                        }
                        chain.doFilter(request, response);
                    }
                });
        registration.addUrlPatterns("/api/v1/public/enquiries");
        registration.setName("enquiryBodyLimit");
        return registration;
    }
}
