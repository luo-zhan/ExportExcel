package io.github.luozhan.excel.cursor;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 游标分页状态（{@link CursorContext} ThreadLocal 载荷）。
 * <p>
 * 多字段复合游标始终使用 {@link #getDbColumns()} 声明的完整键。
 *
 * @author luozhan
 * @since 2026-06-08
 */
@Getter
@RequiredArgsConstructor
public class CursorState {

    /**
     * 用于 SQL 改写的完整游标列，可带表别名前缀，按声明顺序排列。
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
     * 上次分页结束位置的完整键，保留各列的 null 值。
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
     * 只检查目标 SQL，不改写或标记 sqlRewritten，供正常分页/count 探针使用。
     */
    @Setter
    private boolean validationOnly;

    /** 是否已显式更新游标位置，避免全 null 的键被误认为首次查询。 */
    @Getter(AccessLevel.PACKAGE)
    @Setter(AccessLevel.PACKAGE)
    private boolean lastIdsSet;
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
