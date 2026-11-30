package com.microinvent.identity.bootstrap;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Cấu hình {@link AdminBootstrap}: {@code microinvent.bootstrap-admin.*} (biến môi trường BOOTSTRAP_ADMIN_*). */
@Component
@ConfigurationProperties(prefix = "microinvent.bootstrap-admin")
public class BootstrapAdminProperties {

    private String username = "admin";
    private String email = "admin@microinvent.local";
    private String fullName = "Quản trị hệ thống";
    /** Trống = tắt bootstrap. */
    private String password = "";

    public boolean isEnabled() {
        return password != null && !password.isBlank();
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }
}
