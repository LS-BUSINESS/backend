package com.shop.application.settings.repository;

import com.shop.application.settings.entity.AppSetting;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AppSettingRepository extends JpaRepository<AppSetting, String> {
}
