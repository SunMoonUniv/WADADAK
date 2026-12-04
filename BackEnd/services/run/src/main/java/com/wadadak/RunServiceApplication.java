package com.wadadak;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.modulith.Modulithic;

/**
 * run 서비스(개발 정책 11.3). run 모듈과 공유 jar · 계약 jar만 담는다.
 * 공용 서버에서는 run PC에 따로 배포되고, 게이트웨이가 {@code /api/v1/runs/**}를 이 서비스로 보낸다(deploy/run/compose.yaml).
 */
@Modulithic(sharedModules = "common")
@SpringBootApplication
public class RunServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(RunServiceApplication.class, args);
    }
}
