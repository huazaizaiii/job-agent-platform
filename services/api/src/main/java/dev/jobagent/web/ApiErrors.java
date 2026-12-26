package dev.jobagent.web;

import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class ApiErrors {
    @ExceptionHandler(RestClientException.class)
    public ResponseEntity<ProblemDetail> agentError(RestClientException error) {
        if(error instanceof org.springframework.web.client.RestClientResponseException response && (response.getStatusCode().value()==400||response.getStatusCode().value()==409||response.getStatusCode().value()==429||response.getStatusCode().value()==502)){
            try {String detail=new com.fasterxml.jackson.databind.ObjectMapper().readTree(response.getResponseBodyAsString()).path("detail").asText("招聘来源不可用");return ResponseEntity.status(response.getStatusCode()).body(ProblemDetail.forStatusAndDetail(response.getStatusCode(),detail));}
            catch(Exception ignored){}
        }
        if (error instanceof org.springframework.web.client.RestClientResponseException response && response.getStatusCode().value()==422)
            return ResponseEntity.badRequest().body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,"岗位字段格式无效，请检查页面采集结果。"));
        return ResponseEntity.status(502).body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "Agent 服务不可用，请确认 8001 端口服务已启动。"));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> validationError(MethodArgumentNotValidException error) {
        return ResponseEntity.badRequest().body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "请检查简历长度、城市、关键词、薪资和工作年限。"));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ProblemDetail> statusError(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(ProblemDetail.forStatusAndDetail(error.getStatusCode(), error.getReason()));
    }
}
