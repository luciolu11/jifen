package com.lys.points.infrastructure.persistence.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;

public interface MaintenanceMapper {

    /** 幂等地创建月度分区，已存在则直接返回分区名。 */
    @Select("SELECT pt_ensure_month_partition(#{parent}, #{month})")
    String ensureMonthPartition(@Param("parent") String parent, @Param("month") LocalDate month);
}
