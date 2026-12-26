package io.github.xiaotang.novartc.server.config;

import io.github.xiaotang.novartc.server.Interceptor.AdminOperateLogInterceptor;
import io.github.xiaotang.novartc.server.Interceptor.AdminTokenInterceptor;
import io.github.xiaotang.novartc.server.Interceptor.LogInterceptor;
import io.github.xiaotang.novartc.server.Interceptor.TokenInterceptor;
import io.github.xiaotang.novartc.server.social.SocialGuard;
import io.github.xiaotang.novartc.server.social.constants.SocialTimelineConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {
    private final LogInterceptor logInterceptor;
    private final TokenInterceptor tokenInterceptor;
    private final SocialGuard socialGuard;
    private final AdminTokenInterceptor adminTokenInterceptor;
    private final AdminOperateLogInterceptor adminOperateLogInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(logInterceptor)
                .addPathPatterns("/**");

        registry.addInterceptor(tokenInterceptor)
                .addPathPatterns("/api/**")
                .excludePathPatterns(
                        "/api/login",
                        "/api/register",
                        // 图片/视频由浏览器标签直接加载，无法携带 Authorization 头；
                        // 对象所在桶本身已是公共读，此处免登录不扩大暴露面
                        "/api/file/object/**",
                        "/favicon.ico",
                        "/error"
                );

        registry.addInterceptor(socialGuard).addPathPatterns(SocialTimelineConstants.ROOT_PATTERN);

        registry.addInterceptor(adminTokenInterceptor)
                .addPathPatterns("/admin/**")
                .excludePathPatterns(
                        "/admin/auth/login",
                        "/favicon.ico",
                        "/error"
                );

        registry.addInterceptor(adminOperateLogInterceptor)
                .addPathPatterns("/admin/**")
                .excludePathPatterns(
                        "/admin/auth/login",
                        "/favicon.ico",
                        "/error"
                );
    }
}
