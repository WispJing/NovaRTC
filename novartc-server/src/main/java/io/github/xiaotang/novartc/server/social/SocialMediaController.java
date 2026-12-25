package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.annotation.IgnoreResponseAdvice;
import io.github.xiaotang.novartc.server.config.UserContextHolder;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

import static io.github.xiaotang.novartc.server.social.constants.SocialMediaConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.API_ROOT;

/** 动态图片的所有变体都需要登录，客户端只能提供媒体 ID，不能指定桶或对象路径。 */
@RestController
@RequestMapping(API_ROOT)
@RequiredArgsConstructor
public class SocialMediaController {
    public record Profile(String userId) {}
    private final SocialMediaService media;

    @PostMapping(UPLOAD_ROUTE)
    public SocialMediaService.Upload upload(@RequestParam(FILE) MultipartFile file) {
        return media.upload(UserContextHolder.getUserId(), file);
    }

    @IgnoreResponseAdvice
    @GetMapping(READ_ROUTE)
    public void read(@PathVariable(ID) String id, @RequestParam(name = VARIANT, defaultValue = ORIGINAL) String variant,
                     HttpServletResponse response) throws IOException {
        media.stream(UserContextHolder.getUserId(), id, variant, response);
    }

    @PostMapping(GET_COVER_ROUTE)
    public SocialMediaService.Cover cover(@RequestBody(required = false) Profile profile) {
        return media.cover(UserContextHolder.getUserId(), profile == null ? null : profile.userId());
    }

    @PostMapping(SET_COVER_ROUTE)
    public SocialMediaService.Cover setCover(@RequestBody SocialMediaService.Cover request) {
        return media.setCover(UserContextHolder.getUserId(), request.mediaId());
    }
}
