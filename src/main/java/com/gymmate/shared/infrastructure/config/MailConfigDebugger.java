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

  @Value("${app.email.from.address:NOT_SET}")
  private String fromAddress;

  @Value("${spring.mail.properties.mail.smtp.starttls.enable:false}")
  private boolean startTlsEnabled;

  @Value("${spring.mail.properties.mail.smtp.ssl.enable:false}")
  private boolean sslEnabled;

  @PostConstruct
  public void logMailConfig() {
    log.info("=================================================");
    log.info("MAIL CONFIGURATION DEBUG (dev)");
    log.info("=================================================");
    log.info("SMTP Host: {}", mailHost);
    log.info("SMTP Port: {}", mailPort);
    log.info("From address: {}", fromAddress);
    log.info("STARTTLS enabled: {}, SSL enabled: {}", startTlsEnabled, sslEnabled);
    log.info("Username configured: {}", !"NOT_SET".equals(mailUsername));
    log.info("Password configured: {}", !"NOT_SET".equals(mailPassword) && !mailPassword.isBlank());
    log.info("=================================================");
  }
}
