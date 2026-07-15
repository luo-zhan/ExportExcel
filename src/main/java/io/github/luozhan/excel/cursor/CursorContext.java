package io.github.luozhan.excel.cursor;

/**
 * 游标分页上下文（ThreadLocal）
 * <p>
 * 仅在 Excel 导出场景下激活，对普通分页查询无任何影响。
 * AOP 设置上下文 → MyBatis 拦截器读取上下文修改 SQL → AOP 更新 lastId → 循环。
 * <p>
 * 生命周期由 {@code ExportExcelAspect#cursorBatchWrite} 的 try-finally 显式管理。
 *
 * @author luozhan
 * @since 2026-06-08
 */
public class CursorContext {

    private static final ThreadLocal<CursorState> STATE = new ThreadLocal<>();

    /**
     * 激活游标分页上下文（多字段复合游标）。
     *
     * @param dbColumns    数据库列名数组（可包含表别名前缀），用于 SQL 改造，长度&gt;1 时使用元组比较
     * @param voFieldNames VO 字段名数组，与 dbColumns 一一对应，用于从返回对象提取 lastId
     * @param batchSize    每批查询数量
     * @param voClass      导出 VO 类型，用于拦截器匹配目标 SQL
     * @param entityClass  Mapper 实际返回的实体类型（可选，DO→VO 场景使用），{@code Void.class} 表示无实体映射
     */
    public static void activate(String[] dbColumns, String[] voFieldNames, int batchSize,
                                Class<?> voClass, Class<?> entityClass) {
        if (dbColumns == null || dbColumns.length == 0) {
            throw new IllegalArgumentException("dbColumns 不能为空");
        }
        if (voFieldNames == null || voFieldNames.length != dbColumns.length) {
            throw new IllegalArgumentException("voFieldNames 长度必须与 dbColumns 一致");
        }
        Object[] lastIds = new Object[dbColumns.length];
        STATE.set(new CursorState(dbColumns, voFieldNames, batchSize, lastIds, voClass, entityClass));
    }

    /**
     * 获取当前游标状态（未激活时返回 {@code null}）。
     */
    public static CursorState get() {
        return STATE.get();
    }

    /**
     * 判断游标分页是否已激活。
     */
    public static boolean isActive() {
        return STATE.get() != null;
    }

    /**
     * 更新 lastIds（每批查询后由 AOP 调用）。
     * <p>
     * 只更新非 null 的元素，null 位置保留该字段之前的值。
     * left join 场景下 tie-breaker 字段可能为 null，此时沿用上一批次该字段的有效值。
     */
    public static void updateLastIds(Object[] lastIds) {
        CursorState state = STATE.get();
        if (state == null) {
            return;
        }
        int expectedLen = state.getDbColumns().length - state.getStartIndex();
        if (lastIds == null || lastIds.length != expectedLen) {
            throw new IllegalArgumentException("lastIds 长度必须为 dbColumns.length - startIndex = " + expectedLen);
        }
        Object[] current = state.getLastIds();
        for (int i = 0; i < lastIds.length; i++) {
            if (lastIds[i] != null) {
                current[state.getStartIndex() + i] = lastIds[i];
            }
        }
    }

    /**
     * 清除游标上下文（导出完成后必须调用）。
     */
    public static void clear() {
        STATE.remove();
    }
}
