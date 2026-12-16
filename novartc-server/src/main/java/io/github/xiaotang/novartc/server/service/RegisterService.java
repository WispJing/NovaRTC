package io.github.xiaotang.novartc.server.service;

import io.github.xiaotang.novartc.common.exception.BusinessException;
import io.github.xiaotang.novartc.common.result.ResultCode;
import io.github.xiaotang.novartc.common.util.MD5Util;
import io.github.xiaotang.novartc.common.util.StringUtil;
import io.github.xiaotang.novartc.server.dto.RegisterDTO;
import io.github.xiaotang.novartc.server.entity.mysql.ImUser;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.regex.Pattern;

/**
 * 注册服务，负责 IM 新用户的入参校验、唯一性校验与用户创建。
 */
@Service
@RequiredArgsConstructor
public class RegisterService {

    /**
     * 邮箱格式校验
     */
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    /**
     * 密码最小长度
     */
    private final int minPasswordLength = 6;

    private final IImUserService imUserService;

    /**
     * 注册新用户，用户编号与邮箱均要求唯一。
     */
    public void register(RegisterDTO dto) {
        validate(dto);
        // 邮箱选填：空字符串统一存为 NULL，避免唯一索引把多个空邮箱判成重复
        dto.setEmail(StringUtils.trimToNull(dto.getEmail()));
        ImUser existingByUserNum = imUserService.selectByUserNum(dto.getUserNum());
        if (existingByUserNum != null) {
            // 同一份注册信息重复提交（双击、请求重放等）视为幂等成功，避免“已注册成功却提示失败”。
            if (isSameRegistration(existingByUserNum, dto)) {
                return;
            }
            throw new BusinessException(ResultCode.REGISTER_USER_NUM_EXISTS);
        }
        ImUser existingByEmail = imUserService.selectByEmail(dto.getEmail());
        if (existingByEmail != null) {
            if (isSameRegistration(existingByEmail, dto)) {
                return;
            }
            throw new BusinessException(ResultCode.REGISTER_EMAIL_EXISTS);
        }

        ImUser user = new ImUser();
        user.setId(StringUtil.uuid32());
        user.setUserNum(dto.getUserNum());
        user.setUsername(dto.getUsername());
        user.setPassword(MD5Util.md5(dto.getPassword()));
        user.setEmail(dto.getEmail());
        user.setIsAdmin(false);
        user.setIsDeleted(false);
        try {
            imUserService.save(user);
        } catch (DuplicateKeyException e) {
            // 唯一索引兜底并发注册：另一个相同请求已先写入则幂等成功，否则返回明确的业务错误。
            ImUser concurrentByUserNum = imUserService.selectByUserNum(dto.getUserNum());
            if (concurrentByUserNum != null) {
                if (isSameRegistration(concurrentByUserNum, dto)) {
                    return;
                }
                throw new BusinessException(ResultCode.REGISTER_USER_NUM_EXISTS);
            }
            ImUser concurrentByEmail = imUserService.selectByEmail(dto.getEmail());
            if (concurrentByEmail != null) {
                if (isSameRegistration(concurrentByEmail, dto)) {
                    return;
                }
                throw new BusinessException(ResultCode.REGISTER_EMAIL_EXISTS);
            }
            throw new BusinessException(ResultCode.REGISTER_USER_NUM_EXISTS);
        }
    }

    /**
     * 判断已有用户与本次注册信息是否完全一致，用于处理重复提交。
     */
    private boolean isSameRegistration(ImUser existing, RegisterDTO dto) {
        return StringUtils.equals(existing.getUserNum(), dto.getUserNum())
                && StringUtils.equals(existing.getUsername(), dto.getUsername())
                && StringUtils.equals(existing.getEmail(), dto.getEmail())
                && StringUtils.equals(existing.getPassword(), MD5Util.md5(dto.getPassword()));
    }

    /**
     * 注册入参基础校验。
     */
    private void validate(RegisterDTO dto) {
        if (dto == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        if (StringUtils.isBlank(dto.getUserNum())) {
            throw new BusinessException(ResultCode.PARAM_ERROR.code(), "用户编号不能为空");
        }
        if (StringUtils.isBlank(dto.getUsername())) {
            throw new BusinessException(ResultCode.PARAM_ERROR.code(), "用户名不能为空");
        }
        if (StringUtils.isBlank(dto.getPassword()) || dto.getPassword().length() < minPasswordLength) {
            throw new BusinessException(ResultCode.PARAM_ERROR.code(), "密码长度不能少于6位");
        }
        // 邮箱非必填，仅填写了才校验格式
        if (StringUtils.isNotBlank(dto.getEmail())
                && !EMAIL_PATTERN.matcher(dto.getEmail().trim()).matches()) {
            throw new BusinessException(ResultCode.PARAM_ERROR.code(), "邮箱格式不正确");
        }
    }
}
