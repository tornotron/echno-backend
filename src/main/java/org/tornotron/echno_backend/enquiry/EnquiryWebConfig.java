package org.tornotron.echno_backend.enquiry;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Refuses an oversized enquiry before its body is read. */
@Configuration(proxyBeanMethods = false)
public class EnquiryWebConfig implements WebMvcConfigurer {

    static final long MAX_BODY_BYTES = 16 * 1024;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                long length = request.getContentLengthLong();
                if ("POST".equals(request.getMethod()) && (length < 0 || length > MAX_BODY_BYTES)) {
                    response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
                    return false;
                }
                return true;
            }
        }).addPathPatterns("/api/v1/public/enquiries");
    }
}
