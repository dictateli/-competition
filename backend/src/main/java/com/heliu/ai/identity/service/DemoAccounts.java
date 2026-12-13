package com.heliu.ai.identity.service;

import com.heliu.ai.identity.domain.UserEntity;
import com.heliu.ai.identity.domain.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;

public final class DemoAccounts {
    private DemoAccounts() {}
    public static void seed(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        if (userRepository.count() > 0) return;
        userRepository.save(new UserEntity(
                "user-linran", "ws-demo", "linran",
                passwordEncoder.encode("heliu123"),
                "林然", "产品负责人", "linran@heliu.ai"));
        userRepository.save(new UserEntity(
                "user-zhao", "ws-demo", "zhao",
                passwordEncoder.encode("heliu123"),
                "赵启", "项目经理", "zhao@heliu.ai"));
        userRepository.save(new UserEntity(
                "user-demo", "ws-demo", "demo",
                passwordEncoder.encode("demo1234"),
                "演示账号", "成员", "demo@heliu.ai"));
    }
}
