package com.lys.points.infrastructure.persistence.po;

import java.time.Instant;

public class AppInfo {

    private Long id;
    private String appId;
    private String appName;
    private String appSecret;
    private Instant secretRotatedAt;
    private String prevSecret;
    private Instant prevSecretExpireAt;
    private String status;
    private String ipWhitelist;
    private String contact;
    private Instant createdAt;
    private Instant updatedAt;

    public boolean isEnabled() {
        return "ENABLED".equals(status);
    }

    /** 密钥轮换期间旧密钥仍然有效，给接入方留出切换窗口。 */
    public boolean isPrevSecretUsableAt(Instant now) {
        return prevSecret != null && prevSecretExpireAt != null && prevSecretExpireAt.isAfter(now);
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getAppId() {
        return appId;
    }

    public void setAppId(String appId) {
        this.appId = appId;
    }

    public String getAppName() {
        return appName;
    }

    public void setAppName(String appName) {
        this.appName = appName;
    }

    public String getAppSecret() {
        return appSecret;
    }

    public void setAppSecret(String appSecret) {
        this.appSecret = appSecret;
    }

    public Instant getSecretRotatedAt() {
        return secretRotatedAt;
    }

    public void setSecretRotatedAt(Instant secretRotatedAt) {
        this.secretRotatedAt = secretRotatedAt;
    }

    public String getPrevSecret() {
        return prevSecret;
    }

    public void setPrevSecret(String prevSecret) {
        this.prevSecret = prevSecret;
    }

    public Instant getPrevSecretExpireAt() {
        return prevSecretExpireAt;
    }

    public void setPrevSecretExpireAt(Instant prevSecretExpireAt) {
        this.prevSecretExpireAt = prevSecretExpireAt;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getIpWhitelist() {
        return ipWhitelist;
    }

    public void setIpWhitelist(String ipWhitelist) {
        this.ipWhitelist = ipWhitelist;
    }

    public String getContact() {
        return contact;
    }

    public void setContact(String contact) {
        this.contact = contact;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
