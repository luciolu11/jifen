-- 流水与明细的月度分区
-- 分区由函数按需创建，PartitionMaintainJob 会提前 3 个月调用它；这里先铺满 2026-01 ~ 2028-12。

CREATE OR REPLACE FUNCTION pt_ensure_month_partition(p_parent TEXT, p_month DATE)
RETURNS TEXT
LANGUAGE plpgsql
AS $$
DECLARE
    v_start DATE := date_trunc('month', p_month)::DATE;
    v_end   DATE := (date_trunc('month', p_month) + INTERVAL '1 month')::DATE;
    v_name  TEXT := p_parent || '_' || to_char(v_start, 'YYYYMM');
BEGIN
    IF to_regclass(v_name) IS NOT NULL THEN
        RETURN v_name;
    END IF;
    EXECUTE format(
        'CREATE TABLE %I PARTITION OF %I FOR VALUES FROM (%L) TO (%L)',
        v_name, p_parent, v_start::TIMESTAMPTZ, v_end::TIMESTAMPTZ);
    RETURN v_name;
END;
$$;

COMMENT ON FUNCTION pt_ensure_month_partition(TEXT, DATE) IS
    '幂等地创建指定月份的分区。已存在则直接返回，可安全重复调用。';

DO $$
DECLARE
    m DATE := DATE '2026-01-01';
BEGIN
    WHILE m < DATE '2029-01-01' LOOP
        PERFORM pt_ensure_month_partition('pt_transaction', m);
        PERFORM pt_ensure_month_partition('pt_transaction_entry', m);
        m := (m + INTERVAL '1 month')::DATE;
    END LOOP;
END;
$$;
