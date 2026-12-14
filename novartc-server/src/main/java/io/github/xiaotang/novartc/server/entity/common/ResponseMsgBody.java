package io.github.xiaotang.novartc.server.entity.common;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.github.xiaotang.novartc.common.enums.ExceptionEnum;
import io.github.xiaotang.novartc.common.util.JacksonUtil;

import java.util.HashMap;
import java.util.Map;

/**
 * @author Tang_J on 2025/3/2 2:59
 * @Description TODO
 **/
public class ResponseMsgBody {
    private enum Status {
        SUCCESS(200, "处理成功！"), FAIL(404, "处理失败！");

        private final int code;
        private final String message;

        Status(int code, String message) {
            this.code = code;
            this.message = message;
        }
    }

    /**
     * 状态码
     */
    private int code;
    /**
     * 提示信息
     */
    private String msg;

    /**
     * 服务器要返回给浏览器的数据
     */
    private Map<String, Object> body = new HashMap<>();

    public static ResponseMsgBody success() {
        return of(Status.SUCCESS);
    }

    public static ResponseMsgBody fail() {
        return of(Status.FAIL);
    }

    private static ResponseMsgBody of(Status status) {
        ResponseMsgBody rmb = new ResponseMsgBody();
        rmb.setCode(status.code);
        rmb.setMsg(status.message);
        return rmb;
    }

    public ResponseMsgBody addErr(int code, Object value) {
        this.getBody().put("errCode", code);
        return addErr(value);
    }

    public ResponseMsgBody addErr(Object value) {
        this.getBody().put("errMsg", value);
        return this;
    }

    public ResponseMsgBody addTokenErr() {
        this.getBody().put("tokenErr", Status.FAIL.code);
        return this;
    }

    public ResponseMsgBody addMap(Map<String, Object> map) {
        this.getBody().putAll(map);
        return this;
    }

    public ResponseMsgBody add(String key, Object value) {
        this.getBody().put(key, value);
        return this;
    }

    public ResponseMsgBody addData(Object value) {
        this.getBody().put("data", value);
        return this;
    }

    public static ResponseMsgBody invalidRequestParam() {
        return ResponseMsgBody.fail().addErr(ExceptionEnum.INVALID_PARAM_ERROR.getValue(), ExceptionEnum.INVALID_PARAM_ERROR.getContent());
    }

    @JsonIgnore
    public Object getData() {
        return this.body.get("data");
    }

    public ResponseMsgBody addDataJson(Object dataObj) {
        try {
            String dataJson = JacksonUtil.toJson(dataObj);
            this.getBody().put("dataJson", dataJson);
        } catch (Exception e) {
            e.printStackTrace();
        }
        return this;
    }

    @JsonIgnore
    public String getDataJson() {
        return (String) this.getBody().get("dataJson");
    }

    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public String getMsg() {
        return msg;
    }

    public void setMsg(String msg) {
        this.msg = msg;
    }

    public Map<String, Object> getBody() {
        return body;
    }
}
