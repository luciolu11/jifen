package com.lys.points.infrastructure.persistence.mapper;

import com.lys.points.infrastructure.persistence.po.AdminRows;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

public interface AdminMapper {

    AdminRows.User selectUserByUsername(@Param("username") String username);

    int insertUser(@Param("u") AdminRows.User user, @Param("now") Instant now);

    int updateLastLogin(@Param("id") Long id, @Param("now") Instant now);

    /** 审计日志只允许插入；生产环境通过数据库权限回收该表的 UPDATE/DELETE。 */
    int insertAuditLog(@Param("l") AdminRows.AuditLog log);

    List<AdminRows.AuditLog> selectAuditLogs(@Param("operatorId") String operatorId,
                                             @Param("targetType") String targetType,
                                             @Param("targetId") String targetId,
                                             @Param("size") int size);

    int insertAdjust(@Param("a") AdminRows.Adjust adjust, @Param("now") Instant now);

    AdminRows.Adjust selectAdjustById(@Param("id") Long id);

    int updateAdjustStatus(@Param("id") Long id,
                           @Param("status") String status,
                           @Param("txnNo") String txnNo,
                           @Param("approvedBy") String approvedBy,
                           @Param("rejectRemark") String rejectRemark,
                           @Param("now") Instant now);

    List<AdminRows.Adjust> selectAdjusts(@Param("status") String status, @Param("size") int size);
}
