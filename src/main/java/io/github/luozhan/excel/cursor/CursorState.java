package io.github.luozhan.excel.cursor;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 游标分页状态（{@link CursorContext} ThreadLocal 载荷）。
 * <p>
 * 支持多字段复合游标：{@link #getDbColumns()} 长度&gt;1 时启用元组比较。
 *
 * @author luozhan
 * @since 2026-06-08
 */
@Getter
@RequiredArgsConstructor
public class CursorState {

    /**
     * 数据库列名数组（用于SQL改造），可包含表别名前缀；长度&gt;1 时启用元组比较
     */
    private final String[] dbColumns;
    /**
     * VO字段名数组（用于从返回对象提取lastId），与 {@link #dbColumns} 一一对应
     */
    private final String[] voFieldNames;
    /**
     * 每页数量
     */
    private final int batchSize;
    /**
     * 上次分页的结束位置ID数组，长度&gt;1 时启用元组比较
     */
    private final Object[] lastIds;
    /**
     * 导出VO类型，用于拦截器匹配目标SQL
     */
    private final Class<?> voClass;
    /**
     * Mapper实际返回的实体类型（DO→VO场景），{@code Void.class} 表示无实体映射
     */
    private final Class<?> entityClass;
    /**
     * ORDER BY 字段在 dbColumns 中的起始索引，默认 0。
     * 拦截器首次执行时根据原始 SQL 的 ORDER BY 解析后设置。
     */
    @Setter
    private int startIndex = 0;
    /**
     * 所有参与游标的字段的统一方向，true=DESC，false=ASC（默认）。
     */
    @Setter
    private boolean desc;
    /**
     * 本批次目标 SQL 是否已被拦截器成功改写（追加游标条件 + LIMIT）。
     * <p>
     * 每批查询前由 AOP 重置为 false，拦截器改写成功后置为 true；
     * AOP 据此校验游标分页真实生效，防止无 LIMIT 的全量 SQL 被循环执行。
     */
    @Setter
    private boolean sqlRewritten;
    /**
     * 游标激活期间被拦截到、但因返回类型不匹配而跳过改写的 Mapper 返回类型，
     * 用于游标未生效时的诊断提示（典型误配：VO≠Entity 且 @CursorEntity 未配置）。
     */
    private final Set<String> skippedResultTypes = new LinkedHashSet<>();

    /**
     * 记录一个因返回类型不匹配而被跳过的 Mapper 返回类型。
     */
    public void recordSkippedResultType(Class<?> resultType) {
        if (resultType != null) {
            skippedResultTypes.add(resultType.getName());
        }
    }

}
