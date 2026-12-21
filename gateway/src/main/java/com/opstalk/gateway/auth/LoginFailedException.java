package com.opstalk.gateway.auth;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;

/** 아이디·비밀번호 불일치 (401 LOGIN_FAILED). 어느 쪽이 틀렸는지는 알려 주지 않습니다. */
public class LoginFailedException extends BusinessException {

    public LoginFailedException() {
        super(ErrorCode.LOGIN_FAILED);
    }
}
