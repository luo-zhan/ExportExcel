package io.github.luozhan.excel.cursor;

import java.lang.reflect.Field;

/**
 * 游标分页元数据
 * <p>
 * 描述一个 VO 类启用游标分页所需的全部静态信息：
 * <ul>
 *     <li>{@link #dbColumns()}：数据库列名数组（按 {@link CursorField#order()} 排序）</li>
 *     <li>{@link #voFieldNames()}：与 dbColumns 一一对应的 VO 字段名</li>
 *     <li>{@link #entityClass()}：来自类级 {@link CursorEntity}，通过该类和sql的ResultType匹配，以判断是否为需要改写的sol</li>
 * </ul>
 *
 * @author luozhan
 * @since 2026-06-10
 */
public final class CursorMetadata {

    private final Field[] voFields;
    private final String[] dbColumns;
    private final String[] voFieldNames;
    private final Class<?> entityClass;

    public CursorMetadata(Field[] voFields, String[] dbColumns, Class<?> entityClass) {
        this.voFields = voFields;
        this.dbColumns = dbColumns;
        this.entityClass = entityClass;
        this.voFieldNames = new String[voFields.length];
        for (int i = 0; i < voFields.length; i++) {
            this.voFieldNames[i] = voFields[i].getName();
        }
    }

    public String[] dbColumns() {
        return dbColumns;
    }

    public String[] voFieldNames() {
        return voFieldNames;
    }

    public Class<?> entityClass() {
        return entityClass;
    }

    public int size() {
        return voFields.length;
    }

    /**
     * 从一条 VO 记录中按 {@link CursorField#order()} 顺序提取所有游标字段的值，
     * 用作下一批查询的完整游标键。
     *
     * @param record 上一批最后一条记录
     * @return 与 {@link #dbColumns()} 等长的游标值数组，保留 null 值
     */
    public Object[] extractLastIds(Object record) {
        Object[] lastIds = new Object[voFields.length];
        for (int i = 0; i < voFields.length; i++) {
            Field field = voFields[i];
            try {
                lastIds[i] = field.get(record);
            } catch (IllegalAccessException e) {
                throw new RuntimeException("读取游标字段 '" + field.getName() + "' 失败", e);
            }
        }
        return lastIds;
    }
}
