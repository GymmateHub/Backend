package com.gymmate.shared.infrastructure.config;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("dev")
@Slf4j
public class MailConfigDebugger {

  @Value("${spring.mail.password:NOT_SET}")
  private String mailPassword;

  @Value("${spring.mail.username:NOT_SET}")
  private String mailUsername;

  @Value("${spring.mail.host:NOT_SET}")
  private String mailHost;

  @Value("${spring.mail.port:0}")
  private int mailPort;

  @PostConstruct
  public void logMailConfig() {
    log.info("=================================================");
    log.info("MAIL CONFIGURATION DEBUG (dev)");
    log.info("=================================================");
    log.info("Host: {}", mailHost);
    log.info("Port: {}", mailPort);
    log.info("Username configured: {}", !"NOT_SET".equals(mailUsername));
    log.info("Password configured: {}", !"NOT_SET".equals(mailPassword) && !mailPassword.isBlank());
    log.info("=================================================");
  }
}
