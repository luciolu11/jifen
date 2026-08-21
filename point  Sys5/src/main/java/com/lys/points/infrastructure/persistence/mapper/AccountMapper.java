package com.lys.points.infrastructure.persistence.mapper;

import com.lys.points.domain.account.PointAccount;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

public interface AccountMapper {

    /**
     * 自动开户。使用 ON CONFLICT DO NOTHING，比「先查再插」少一次往返且天然并发安全。
     */
    int insertIgnore(@Param("a") PointAccount account, @Param("now") Instant now);

    /** 取得账户行的排他锁。这是本系统并发正确性的基石，所有写操作都必须先调它。 */
    PointAccount lockByKey(@Param("appId") String appId,
                           @Param("userId") String userId,
                           @Param("pointType") String pointType);

    PointAccount lockById(@Param("id") Long id);

    PointAccount selectByKey(@Param("appId") String appId,
                             @Param("userId") String userId,
                             @Param("pointType") String pointType);

    PointAccount selectById(@Param("id") Long id);

    /**
     * 更新余额，带乐观锁校验。
     * <p>
     * 悲观锁已保证串行，这里的版本比对理论上永远不会失败；一旦返回 0，说明有代码路径绕过了账户锁，
     * 这个信号比事后对账发现差异要早得多。
     */
    int updateBalance(@Param("a") PointAccount account, @Param("now") Instant now);

    int updateStatus(@Param("id") Long id,
                     @Param("status") String status,
                     @Param("now") Instant now);

    int updateLastSettleAt(@Param("id") Long id, @Param("now") Instant now);

    /** 会话级 lock_timeout，避免锁等待无限堆积演变成连接池耗尽。 */
    void setLockTimeout(@Param("value") String value);

    List<PointAccount> selectPage(@Param("appId") String appId,
                                  @Param("userId") String userId,
                                  @Param("lastId") Long lastId,
                                  @Param("size") int size);

    List<Long> selectIdRange(@Param("lastId") Long lastId, @Param("size") int size);

    long countAll();
}
