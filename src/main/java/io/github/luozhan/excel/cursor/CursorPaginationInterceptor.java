package io.github.luozhan.excel.cursor;

import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.AnalyticExpression;
import net.sf.jsqlparser.expression.BinaryExpression;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.ExpressionVisitorAdapter;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.JdbcParameter;
import net.sf.jsqlparser.expression.JsonAggregateFunction;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.MySQLGroupConcat;
import net.sf.jsqlparser.expression.Parenthesis;
import net.sf.jsqlparser.expression.RowConstructor;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.conditional.OrExpression;
import net.sf.jsqlparser.expression.operators.conditional.XorExpression;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.GreaterThan;
import net.sf.jsqlparser.expression.operators.relational.IsNullExpression;
import net.sf.jsqlparser.expression.operators.relational.MinorThan;
import net.sf.jsqlparser.parser.CCJSqlParserTokenManager;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.parser.SimpleCharStream;
import net.sf.jsqlparser.parser.StringProvider;
import net.sf.jsqlparser.parser.Token;
import net.sf.jsqlparser.parser.TokenMgrException;
import net.sf.jsqlparser.parser.feature.FeatureConfiguration;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.*;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.*;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.reflection.property.PropertyTokenizer;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 在 Executor.query 入口校验目标查询，使用同一棵 AST 改写最外层游标条件、排序和 LIMIT。
 * 用新的 BoundSql 和 MappedStatement 让执行器的缓存键与最终 SQL 及参数一致。
 */
@Intercepts(@Signature(type = Executor.class, method = "query",
        args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}))
public class CursorPaginationInterceptor implements Interceptor {

    private static final Logger log = LoggerFactory.getLogger(CursorPaginationInterceptor.class);
    private static final String IDENTIFIER = "(?:[\\p{L}_$][\\p{L}\\p{N}_$]*|`(?:``|[^`])+`|\"(?:\"\"|[^\"])+\")";
    private static final Pattern COLUMN_NAME = Pattern.compile(IDENTIFIER + "(?:\\." + IDENTIFIER + ")*");
    private static final Pattern IDENTIFIER_PART = Pattern.compile(IDENTIFIER);
    // JSqlParser 4.6 将大部分聚合函数解析为普通 Function。
    private static final Set<String> AGGREGATES = new HashSet<>(Arrays.asList(
            "count", "count_big", "sum", "avg", "min", "max", "any_value", "group_concat", "string_agg", "listagg",
            "array_agg", "array_concat_agg", "collect", "collect_list", "collect_set", "xmlagg", "json_agg", "jsonb_agg",
            "json_object_agg", "jsonb_object_agg", "json_arrayagg", "json_objectagg", "bit_and", "bit_or", "bit_xor",
            "bool_and", "bool_or", "every", "std", "stddev", "stddev_pop", "stddev_samp", "variance", "var_pop",
            "var_samp", "median", "percentile_cont", "percentile_disc", "mode", "covar_pop", "covar_samp", "corr",
            "regr_count", "regr_slope", "regr_intercept", "regr_r2", "regr_avgx", "regr_avgy", "regr_sxx", "regr_syy", "regr_sxy"));

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        CursorState state = CursorContext.get();
        if (state == null) {
            return invocation.proceed();
        }
        Object[] args = invocation.getArgs();
        MappedStatement ms = (MappedStatement) args[0];
        Class<?> resultType = extractResultType(ms);
        if (resultType == null || !(resultType.equals(state.getVoClass())
                || (resultType != Void.class && resultType.equals(state.getEntityClass())))) {
            state.recordSkippedResultType(resultType);
            log.debug("游标分页跳过返回类型不匹配的 SQL：{}", ms.getId());
            return invocation.proceed();
        }

        try {
            BoundSql boundSql = ms.getBoundSql(args[1]);
            List<ParameterMapping> mappings = boundSql.getParameterMappings();
            if (mappings == null) {
                mappings = Collections.emptyList();
            }
            Select select = parseSelect(numberParameters(boundSql.getSql(), mappings.size()));
            PlainSelect plain = (PlainSelect) select.getSelectBody();
            List<Column> columns = new ArrayList<>(state.getDbColumns().length);
            for (String name : state.getDbColumns()) {
                columns.add(cursorColumn(name));
            }
            boolean desc = validateOrder(plain, columns);
            state.setDesc(desc);
            if (!state.isValidationOnly()) {
                BitSet retained = retainedParameters(plain, mappings.size());
                Object[] lastIds = state.isLastIdsSet() ? state.getLastIds().clone() : null;
                rewrite(plain, columns, lastIds, mappings.size(), desc, state.getBatchSize());
                BoundSql rewritten = bindParameters(ms, boundSql, select.toString(), mappings, retained, lastIds);
                args[0] = wrapMappedStatement(ms, rewritten);
                state.setSqlRewritten(true);
            }
        } catch (IllegalStateException e) {
            throw new IllegalStateException("游标分页 SQL [" + ms.getId() + "]：" + e.getMessage(), e);
        }
        return invocation.proceed();
    }

    private Class<?> extractResultType(MappedStatement ms) {
        List<ResultMap> resultMaps = ms.getResultMaps();
        return resultMaps == null || resultMaps.isEmpty() ? null : resultMaps.get(0).getType();
    }

    private Select parseSelect(String sql) {
        Statement statement;
        try {
            // Statement() 要求读到 EOF；parseStatement 只执行一次解析，并保留解析超时保护。
            statement = CCJSqlParserUtil.parseStatement(CCJSqlParserUtil.newParser(sql).withAllowComplexParsing(true));
        } catch (JSQLParserException e) {
            throw new IllegalStateException("无法解析为单条 SELECT（语法错误、多语句或不支持的语法）", e);
        }
        if (!(statement instanceof Select) || !(((Select) statement).getSelectBody() instanceof PlainSelect)) {
            throw new IllegalStateException("只支持顶层普通 SELECT，不支持 UNION 等集合查询");
        }
        Select select = (Select) statement;
        PlainSelect plain = (PlainSelect) select.getSelectBody();
        if (plain.getDistinct() != null || plain.getGroupBy() != null || plain.getHaving() != null) {
            throw new IllegalStateException("不支持顶层 DISTINCT、GROUP BY 或 HAVING");
        }
        if (plain.getFromItem() == null || plain.getIntoTables() != null || plain.isForUpdate()
                || plain.getFetch() != null || plain.getTop() != null || plain.getFirst() != null || plain.getSkip() != null
                || plain.getOracleHierarchical() != null || plain.isOracleSiblings() || plain.getWindowDefinitions() != null
                || plain.getKsqlWindow() != null || plain.isEmitChanges() || plain.getForXmlPath() != null) {
            throw new IllegalStateException("查询包含不支持游标改写的顶层 SELECT 子句");
        }
        ExpressionVisitorAdapter visitor = new ExpressionVisitorAdapter() {
            @Override
            public void visit(Function function) {
                List<String> name = function.getMultipartName();
                if (function.isDistinct() || function.isUnique() || function.getKeep() != null
                        || AGGREGATES.contains(identifierKey(name.get(name.size() - 1)))) {
                    rejectAggregate();
                }
                super.visit(function);
                if (function.getNamedParameters() != null) {
                    function.getNamedParameters().accept(this);
                }
            }

            @Override
            public void visit(MySQLGroupConcat expression) {
                rejectAggregate();
            }

            @Override
            public void visit(JsonAggregateFunction expression) {
                rejectAggregate();
            }

            @Override
            public void visit(AnalyticExpression expression) {
                rejectAggregate();
            }

            @Override
            public void visit(SubSelect subSelect) {
                // 只判断顶层 SELECT 的语义，不进入标量子查询。
            }
        };
        for (SelectItem item : plain.getSelectItems()) {
            item.accept(visitor);
        }
        if (plain.getOrderByElements() != null) {
            for (OrderByElement order : plain.getOrderByElements()) {
                order.getExpression().accept(visitor);
            }
        }
        return select;
    }

    private static void rejectAggregate() {
        throw new IllegalStateException("不支持顶层 SELECT 中的聚合或窗口函数");
    }

    /** 校验排序前缀，并用原 SQL 中的限定符/引号补充 WHERE 所需的真实列。 */
    private boolean validateOrder(PlainSelect plain, List<Column> columns) {
        List<OrderByElement> order = plain.getOrderByElements();
        Map<String, Expression> projectedNames = new HashMap<>();
        for (SelectItem item : plain.getSelectItems()) {
            if (item instanceof SelectExpressionItem) {
                SelectExpressionItem projection = (SelectExpressionItem) item;
                Expression expression = projection.getExpression();
                String name = projection.getAlias() != null ? projection.getAlias().getName()
                        : expression instanceof Column ? ((Column) expression).getColumnName() : null;
                if (name != null) {
                    String key = identifierKey(name);
                    projectedNames.put(key, projectedNames.containsKey(key) ? null : expression);
                }
            }
        }

        if (order == null || order.isEmpty()) {
            // 未限定的 ORDER BY 可能优先引用投影别名，而 WHERE 始终引用真实列。
            for (int i = 0; i < columns.size(); i++) {
                Column column = columns.get(i);
                String key = identifierKey(column.getColumnName());
                if (column.getTable() == null && projectedNames.containsKey(key)) {
                    Expression projection = projectedNames.get(key);
                    if (!(projection instanceof Column) || !matches(column, (Column) projection)) {
                        throw new IllegalStateException("@CursorField " + column + " 被 SELECT 投影覆盖，请声明表别名");
                    }
                    columns.set(i, (Column) projection);
                }
            }
            return false;
        }
        if (order.size() < columns.size()) {
            throw new IllegalStateException("ORDER BY 必须以完整的 @CursorField 声明顺序开头：" + columns);
        }
        boolean desc = !order.get(0).isAsc();
        OrderByElement.NullOrdering defaultNulls = desc ? OrderByElement.NullOrdering.NULLS_LAST
                : OrderByElement.NullOrdering.NULLS_FIRST;
        for (int i = 0; i < columns.size(); i++) {
            OrderByElement element = order.get(i);
            Column expected = columns.get(i);
            Expression expression = element.getExpression();
            if (expression instanceof Column && ((Column) expression).getTable() == null) {
                String key = identifierKey(((Column) expression).getColumnName());
                if (projectedNames.containsKey(key)) {
                    expression = projectedNames.get(key);
                }
            }
            if (!(expression instanceof Column) || !matches(expected, (Column) expression)) {
                throw new IllegalStateException("ORDER BY 第 " + (i + 1) + " 项必须与 @CursorField " + expected + " 匹配");
            }
            if (element.isAsc() == desc) {
                throw new IllegalStateException("ORDER BY 的 @CursorField 排序方向必须一致");
            }
            if (element.getNullOrdering() != null && element.getNullOrdering() != defaultNulls) {
                throw new IllegalStateException("ORDER BY 的 NULLS 顺序不兼容（ASC NULLS FIRST / DESC NULLS LAST）");
            }
            Column actual = (Column) expression;
            columns.set(i, new Column(actual.getTable() == null ? expected.getTable() : actual.getTable(),
                    actual.getColumnName()));
        }
        return desc;
    }

    private boolean matches(Column expected, Column actual) {
        return identifierKey(expected.getColumnName()).equals(identifierKey(actual.getColumnName()))
                && (expected.getTable() == null || actual.getTable() == null
                || sameQualifier(expected.getTable(), actual.getTable()));
    }

    private boolean sameQualifier(Table left, Table right) {
        List<String> leftParts = left.getNameParts();
        List<String> rightParts = right.getNameParts();
        if (leftParts.size() != rightParts.size()) {
            return false;
        }
        for (int i = 0; i < leftParts.size(); i++) {
            if (!identifierKey(leftParts.get(i)).equals(identifierKey(rightParts.get(i)))) {
                return false;
            }
        }
        return true;
    }

    private static String identifierKey(String name) {
        if (name == null) {
            return "";
        }
        if (name.length() > 1 && name.startsWith("`") && name.endsWith("`")) {
            name = name.substring(1, name.length() - 1).replace("``", "`");
        } else if (name.length() > 1 && name.startsWith("\"") && name.endsWith("\"")) {
            name = name.substring(1, name.length() - 1).replace("\"\"", "\"");
        }
        return name.toLowerCase(Locale.ROOT);
    }

    private Column cursorColumn(String name) {
        if (name == null || !COLUMN_NAME.matcher(name).matches()) {
            throw new IllegalStateException("@CursorField 必须声明数据库列名（可带表别名）");
        }
        List<String> parts = new ArrayList<>();
        Matcher matcher = IDENTIFIER_PART.matcher(name);
        while (matcher.find()) {
            parts.add(matcher.group());
        }
        int last = parts.size() - 1;
        String column = parts.get(last);
        if (column.charAt(0) != '`' && column.charAt(0) != '"') {
            parts.set(last, toSnakeCase(column));
        }
        return new Column(parts);
    }

    private String toSnakeCase(String column) {
        StringBuilder snake = new StringBuilder(column.length() + 4);
        for (int i = 0; i < column.length(); i++) {
            char ch = column.charAt(i);
            if (Character.isUpperCase(ch)) {
                if (i > 0 && (Character.isLowerCase(column.charAt(i - 1)) || Character.isDigit(column.charAt(i - 1)))) {
                    snake.append('_');
                }
                ch = Character.toLowerCase(ch);
            }
            snake.append(ch);
        }
        return snake.toString();
    }

    private void rewrite(PlainSelect plain, List<Column> columns, Object[] lastIds, int originalCount,
                         boolean desc, int batchSize) {
        if (lastIds != null) {
            Expression cursor = afterKey(columns, lastIds, originalCount, desc);
            Expression where = plain.getWhere();
            plain.setWhere(where == null ? cursor : new AndExpression(groupDisjunction(where), groupDisjunction(cursor)));
        }

        List<OrderByElement> orderBy = new ArrayList<>(columns.size());
        List<OrderByElement> oldOrder = plain.getOrderByElements();
        for (int i = 0; i < columns.size(); i++) {
            OrderByElement element = oldOrder == null || oldOrder.isEmpty()
                    ? new OrderByElement().withExpression(columns.get(i)).withAsc(!desc) : oldOrder.get(i);
            element.setAscDescPresent(true);
            orderBy.add(element);
        }
        plain.setOrderByElements(orderBy);
        plain.setLimit(new Limit().withRowCount(new LongValue(batchSize)));
        plain.setOffset(null);
    }

    private Expression afterKey(List<Column> columns, Object[] keys, int originalCount, boolean desc) {
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] == null && (keys.length != 2 || i != 1)) {
                throw new IllegalStateException("游标字段 " + columns.get(i) + " 不允许为 null");
            }
        }
        Column first = columns.get(0);
        JdbcParameter firstKey = new JdbcParameter(originalCount + 1, true);
        if (keys.length == 1) {
            return compare(desc ? new MinorThan() : new GreaterThan(), first, firstKey);
        }
        // 双字段允许副键为 null：ASC 时在非空键之前，DESC 时在其后。
        if (keys.length == 2 && (desc || keys[1] == null)) {
            Expression laterGroup = compare(desc ? new MinorThan() : new GreaterThan(), first, firstKey);
            if (desc && keys[1] == null) {
                return laterGroup;
            }
            Column second = columns.get(1);
            Expression laterSecondary = desc
                    ? new OrExpression(compare(new MinorThan(), second, new JdbcParameter(originalCount + 2, true)),
                            isNull(second, false))
                    : isNull(second, true);
            Expression sameGroup = new AndExpression(compare(new EqualsTo(), first, firstKey), groupDisjunction(laterSecondary));
            return new OrExpression(laterGroup, new Parenthesis(sameGroup));
        }
        List<Expression> params = new ArrayList<>(keys.length);
        for (int i = 0; i < keys.length; i++) {
            params.add(new JdbcParameter(originalCount + i + 1, true));
        }
        return compare(desc ? new MinorThan() : new GreaterThan(),
                new RowConstructor().withExprList(new ExpressionList(new ArrayList<>(columns))),
                new RowConstructor().withExprList(new ExpressionList(params)));
    }

    private Expression groupDisjunction(Expression expression) {
        return expression instanceof OrExpression || expression instanceof XorExpression
                ? new Parenthesis(expression) : expression;
    }

    private Expression compare(BinaryExpression expression, Expression left, Expression right) {
        expression.setLeftExpression(left);
        expression.setRightExpression(right);
        return expression;
    }

    private Expression isNull(Column column, boolean not) {
        return new IsNullExpression().withLeftExpression(column).withNot(not);
    }

    /** 先按原 SQL 的词法顺序给每个 JDBC 参数编号，不触碰引号或注释中的问号。 */
    private String numberParameters(String sql, int expectedCount) {
        if (sql == null || sql.trim().isEmpty()) {
            throw new IllegalStateException("目标查询 SQL 为空");
        }
        if (sql.indexOf('?') < 0) {
            requireParameterCount(0, expectedCount);
            return sql;
        }
        CCJSqlParserTokenManager lexer = lexer(sql);
        StringBuilder numbered = new StringBuilder(sql.length());
        int previous = 0;
        int count = 0;
        try {
            for (Token token = lexer.getNextToken(); token.kind != CCJSqlParserTokenManager.EOF; token = lexer.getNextToken()) {
                if ("?".equals(token.image)) {
                    int end = token.absoluteBegin; // JSqlParser 的绝对坐标从 1 起，正好是问号后的字符串索引。
                    if (end <= previous || end > sql.length() || sql.charAt(end - 1) != '?'
                            || (end < sql.length() && Character.isDigit(sql.charAt(end)))) {
                        throw parameterMismatch();
                    }
                    numbered.append(sql, previous, end).append(++count);
                    previous = end;
                }
            }
        } catch (TokenMgrException e) {
            throw new IllegalStateException("无法解析目标 SQL 的词法", e);
        }
        requireParameterCount(count, expectedCount);
        return numbered.append(sql, previous, sql.length()).toString();
    }

    private void requireParameterCount(int actual, int expected) {
        if (actual != expected) {
            throw new IllegalStateException("JDBC 占位符数量与 ParameterMapping 不匹配：" + actual + " != " + expected);
        }
    }

    private BitSet retainedParameters(PlainSelect plain, int count) {
        BitSet retained = new BitSet(count + 1);
        retained.set(1, count + 1);
        String discarded = PlainSelect.orderByToString(plain.getOrderByElements())
                + (plain.getLimit() == null ? "" : plain.getLimit().toString())
                + (plain.getOffset() == null ? "" : plain.getOffset().toString());
        stripNumbers(discarded, index -> {
            if (!retained.get(index)) {
                throw parameterMismatch();
            }
            retained.clear(index);
        });
        return retained;
    }

    private BoundSql bindParameters(MappedStatement ms, BoundSql original, String sql, List<ParameterMapping> originalMappings,
                                    BitSet retained, Object[] lastIds) {
        List<ParameterMapping> mappings = new ArrayList<>();
        Set<String> usedRoots = new HashSet<>(original.getAdditionalParameters().keySet());
        for (ParameterMapping mapping : originalMappings) {
            usedRoots.add(new PropertyTokenizer(mapping.getProperty()).getName());
        }
        String root = "__exportExcelCursor";
        while (usedRoots.contains(root)) {
            root += "_";
        }
        final String cursorRoot = root;
        int originalCount = originalMappings.size();
        String jdbcSql = stripNumbers(sql, index -> {
            if (index <= originalCount) {
                if (!retained.get(index)) {
                    throw parameterMismatch();
                }
                retained.clear(index);
                mappings.add(originalMappings.get(index - 1));
            } else {
                int cursorIndex = index - originalCount - 1;
                if (lastIds == null || cursorIndex >= lastIds.length || lastIds[cursorIndex] == null) {
                    throw parameterMismatch();
                }
                mappings.add(new ParameterMapping.Builder(ms.getConfiguration(), cursorRoot + "[" + cursorIndex + "]",
                        lastIds[cursorIndex].getClass()).build());
            }
        });
        if (!retained.isEmpty()) {
            throw parameterMismatch();
        }
        BoundSql rewritten = new BoundSql(ms.getConfiguration(), jdbcSql, mappings, original.getParameterObject());
        rewritten.getAdditionalParameters().putAll(original.getAdditionalParameters());
        if (lastIds != null) {
            rewritten.setAdditionalParameter(cursorRoot, lastIds);
        }
        return rewritten;
    }

    /** 恢复 JDBC 的裸问号，按最终 SQL 的实际顺序消费编号。 */
    private String stripNumbers(String sql, IntConsumer consumer) {
        if (sql.indexOf('?') < 0) {
            return sql;
        }
        CCJSqlParserTokenManager lexer = lexer(sql);
        StringBuilder jdbc = new StringBuilder(sql.length());
        int previous = 0;
        try {
            for (Token token = lexer.getNextToken(); token.kind != CCJSqlParserTokenManager.EOF; token = lexer.getNextToken()) {
                if (!"?".equals(token.image)) {
                    continue;
                }
                Token number = lexer.getNextToken();
                int end = number.absoluteEnd - 1;
                if (number.kind != CCJSqlParserTokenManager.S_LONG || number.absoluteBegin != token.absoluteEnd
                        || end > sql.length() || token.absoluteBegin <= previous
                        || sql.charAt(token.absoluteBegin - 1) != '?') {
                    throw parameterMismatch();
                }
                int index = Integer.parseInt(number.image);
                if (index < 1) {
                    throw parameterMismatch();
                }
                consumer.accept(index);
                jdbc.append(sql, previous, token.absoluteBegin);
                previous = end;
            }
        } catch (TokenMgrException | NumberFormatException e) {
            throw new IllegalStateException("无法核对改写 SQL 的 JDBC 占位符", e);
        }
        return jdbc.append(sql, previous, sql.length()).toString();
    }

    private CCJSqlParserTokenManager lexer(String sql) {
        CCJSqlParserTokenManager lexer = new CCJSqlParserTokenManager(new SimpleCharStream(new StringProvider(sql)));
        lexer.configuration = new FeatureConfiguration();
        return lexer;
    }

    private IllegalStateException parameterMismatch() {
        return new IllegalStateException("JDBC 占位符编号与 ParameterMapping 不匹配");
    }

    /** 用固定 BoundSql 替换 SqlSource，其余 MappedStatement 元数据保留。 */
    private MappedStatement wrapMappedStatement(MappedStatement ms, BoundSql newBoundSql) {
        MappedStatement.Builder builder = new MappedStatement.Builder(
                ms.getConfiguration(), ms.getId(), parameter -> newBoundSql, ms.getSqlCommandType());
        builder.resource(ms.getResource());
        builder.fetchSize(ms.getFetchSize());
        builder.statementType(ms.getStatementType());
        builder.keyGenerator(ms.getKeyGenerator());
        if (ms.getKeyProperties() != null && ms.getKeyProperties().length > 0) {
            builder.keyProperty(String.join(",", ms.getKeyProperties()));
        }
        if (ms.getKeyColumns() != null && ms.getKeyColumns().length > 0) {
            builder.keyColumn(String.join(",", ms.getKeyColumns()));
        }
        builder.timeout(ms.getTimeout());
        ParameterMap parameterMap = ms.getParameterMap();
        // MappedStatement 会在 BoundSql 没有映射时回退到 ParameterMap；不能补回已删除的旧参数。
        if (newBoundSql.getParameterMappings().isEmpty() && !parameterMap.getParameterMappings().isEmpty()) {
            parameterMap = new ParameterMap.Builder(ms.getConfiguration(), parameterMap.getId(), parameterMap.getType(),
                    Collections.emptyList()).build();
        }
        builder.parameterMap(parameterMap);
        builder.resultMaps(ms.getResultMaps());
        builder.resultSetType(ms.getResultSetType());
        builder.cache(ms.getCache());
        builder.flushCacheRequired(ms.isFlushCacheRequired());
        builder.useCache(ms.isUseCache());
        builder.resultOrdered(ms.isResultOrdered());
        builder.lang(ms.getLang());
        builder.databaseId(ms.getDatabaseId());
        builder.dirtySelect(ms.isDirtySelect());
        if (ms.getResultSets() != null && ms.getResultSets().length > 0) {
            builder.resultSets(String.join(",", ms.getResultSets()));
        }
        return builder.build();
    }
}
