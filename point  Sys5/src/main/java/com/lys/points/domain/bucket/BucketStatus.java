package com.lys.points.domain.bucket;

public enum BucketStatus {

    /** 未到期，可用于消费和冻结 */
    ACTIVE,

    /**
     * 已到期，可用额度已作废，但仍有冻结额度悬挂。
     * 这部分额度的归宿推迟到冻结单结束时决定，否则冻结单会指向一笔已经消失的额度。
     */
    EXPIRED,

    /** 已到期且所有额度都已归位 */
    CLOSED
}
