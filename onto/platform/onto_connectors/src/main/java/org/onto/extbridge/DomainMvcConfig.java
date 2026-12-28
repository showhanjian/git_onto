package org.onto.extbridge;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/** 额外端口子上下文的 MVC 配置（独立于主 Spring Boot 上下文，避免被组件扫描引入）。 */
@Configuration
@EnableWebMvc
public class DomainMvcConfig {}
