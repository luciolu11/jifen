package com.lys.points.infrastructure.persistence.mapper;

import com.lys.points.infrastructure.persistence.po.AppInfo;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public interface AppMapper {

    AppInfo selectByAppId(@Param("appId") String appId);

    List<AppInfo> selectAll();

    int insert(@Param("a") AppInfo app, @Param("now") Instant now);

    int updateStatus(@Param("appId") String appId,
                     @Param("status") String status,
                     @Param("now") Instant now);

    int rotateSecret(@Param("appId") String appId,
                     @Param("newSecret") String newSecret,
                     @Param("prevExpireAt") Instant prevExpireAt,
                     @Param("now") Instant now);

    /** 接入方级配置覆盖，键为 config_key。 */
    List<Map<String, Object>> selectConfigs(@Param("appId") String appId);

    int upsertConfig(@Param("appId") String appId,
                     @Param("key") String key,
                     @Param("value") String value,
                     @Param("now") Instant now);
}
