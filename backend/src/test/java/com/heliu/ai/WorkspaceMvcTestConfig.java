package com.heliu.ai;

import com.heliu.ai.common.WorkspaceContextFilter;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcBuilderCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** Restores workspace routing in business tests that disable security filters. */
@TestConfiguration(proxyBeanMethods = false)
class WorkspaceMvcTestConfig {
    @Bean
    MockMvcBuilderCustomizer workspaceContextCustomizer(WorkspaceContextFilter workspaceFilter) {
        return builder -> builder.addFilters(workspaceFilter);
    }
}
