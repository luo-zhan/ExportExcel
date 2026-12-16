package io.github.luozhan.excel.cursor;

import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.ParameterMap;
import org.apache.ibatis.mapping.ParameterMapping;
import org.apache.ibatis.mapping.ResultMap;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.mapping.SqlSource;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.scripting.defaults.DefaultParameterHandler;
import org.apache.ibatis.scripting.xmltags.XMLLanguageDriver;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CursorPaginationInterceptorTest {

    private final CursorPaginationInterceptor interceptor = new CursorPaginationInterceptor();
    private final Configuration configuration = new Configuration();
    private final Executor executor = mock(Executor.class);

    @AfterEach
    void clearCursorContext() {
        CursorContext.clear();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " LIMIT 10", " LIMIT 10 OFFSET 20", " LIMIT 20, 10"})
    void shouldUseActualLimitAndDefaultToAscendingOnFirstBatch(String originalSuffix) throws Throwable {
        activate(7, "id");

        BoundSql actual = intercept("SELECT * FROM demo" + originalSuffix);

        assertEquals("SELECT * FROM demo ORDER BY id ASC LIMIT 7", actual.getSql());
        assertTrue(actual.getParameterMappings().isEmpty());
        assertTrue(CursorContext.get().isSqlRewritten());
        assertFalse(CursorContext.get().isDesc());
    }

    @ParameterizedTest
    @CsvSource(value = {
            "select * from demo where status = 1 order by id limit 10|SELECT * FROM demo WHERE status = 1 AND id > ? ORDER BY id ASC LIMIT 7",
            "Select * From demo Where status = 1 Order By id Limit 10|SELECT * FROM demo WHERE status = 1 AND id > ? ORDER BY id ASC LIMIT 7",
            "SELECT * FROM demo WHERE age > 18 AND name LIKE '%test%'|SELECT * FROM demo WHERE age > 18 AND name LIKE '%test%' AND id > ? ORDER BY id ASC LIMIT 7",
            "SELECT * FROM demo WHERE x = 1 OR x = 2|SELECT * FROM demo WHERE (x = 1 OR x = 2) AND id > ? ORDER BY id ASC LIMIT 7"
    }, delimiter = '|')
    void shouldAppendScalarCursorToExistingWhere(String sql, String expected) throws Throwable {
        activate(7, "id");
        CursorContext.updateLastIds(new Object[]{0L});

        BoundSql actual = intercept(sql);

        assertEquals(expected, actual.getSql());
        assertEquals(Collections.singletonList(0L), boundValues(actual));
    }

    @Test
    void shouldAppendCursorToJoinWithoutWhere() throws Throwable {
        activate(9, "t.id");
        CursorContext.updateLastIds(new Object[]{5L});

        BoundSql actual = intercept("SELECT t.*, d.name FROM demo t LEFT JOIN dept d ON t.dept_id = d.id");

        assertEquals("SELECT t.*, d.name FROM demo t LEFT JOIN dept d ON t.dept_id = d.id WHERE t.id > ? ORDER BY t.id ASC LIMIT 9",
                actual.getSql());
        assertEquals(Collections.singletonList(5L), boundValues(actual));
    }

    @ParameterizedTest
    @CsvSource({"ASC, false", "DESC, true"})
    void shouldMatchQuotedTableAliasesAndColumnNames(String direction, boolean descending) throws Throwable {
        activate(3, "t.mainId", "t.`secondary_id`");

        BoundSql actual = intercept("SELECT t.* FROM demo AS t ORDER BY `t`.`main_id` " + direction
                + ", `t`.`secondary_id` " + direction);

        assertEquals("SELECT t.* FROM demo AS t ORDER BY `t`.`main_id` " + direction
                + ", `t`.`secondary_id` " + direction + " LIMIT 3", actual.getSql());
        assertEquals(descending, CursorContext.get().isDesc());
    }

    @Test
    void shouldResolveProjectionAliasForWhereButKeepOriginalOrderExpression() throws Throwable {
        activate(11, "id");
        CursorContext.updateLastIds(new Object[]{99});

        BoundSql actual = intercept("SELECT id AS key_alias, other AS id FROM demo ORDER BY key_alias");

        assertEquals("SELECT id AS key_alias, other AS id FROM demo WHERE id > ? ORDER BY key_alias ASC LIMIT 11",
                actual.getSql());
        assertEquals(Collections.singletonList(99), boundValues(actual));
    }

    @Test
    void shouldUseOrderQualifierInCursorPredicateWhenNotDeclared() throws Throwable {
        activate(3, "id");
        CursorContext.updateLastIds(new Object[]{5});

        BoundSql actual = intercept("SELECT t.* FROM demo t JOIN dept d ON d.id = t.dept_id ORDER BY t.id");

        assertEquals("SELECT t.* FROM demo t JOIN dept d ON d.id = t.dept_id WHERE t.id > ? ORDER BY t.id ASC LIMIT 3",
                actual.getSql());
    }

    @ParameterizedTest
    @ValueSource(strings = {"main_id", "secondary_id", "secondary_id, main_id", "main_id, another_id",
            "other_id, main_id, secondary_id", "main_id ASC, secondary_id DESC", "main_id DESC, secondary_id",
            "main_id DESC NULLS FIRST, secondary_id DESC", "main_id, secondary_id NULLS LAST",
            "ABS(main_id), secondary_id", "1, 2"})
    void shouldFailBeforeExecutingIncompatibleOrdering(String order) throws Throwable {
        activate(5, "main_id", "secondary_id");

        assertRejected("SELECT * FROM demo ORDER BY " + order, "ORDER BY");
    }

    @Test
    void shouldRejectOrderFromDifferentTableWithSameColumnName() throws Throwable {
        activate(5, "a.id");

        assertRejected("SELECT a.* FROM demo a JOIN demo b ON a.status = b.status ORDER BY b.id", "ORDER BY");
    }

    @Test
    void shouldNotConfuseUnqualifiedProjectedOrderWithOtherTable() throws Throwable {
        activate(5, "b.id");

        assertRejected("SELECT a.id FROM demo a JOIN demo b ON a.status = b.status ORDER BY id", "ORDER BY");
    }

    @Test
    void shouldRejectProjectionWithSameNameButDifferentValue() throws Throwable {
        activate(5, "id");

        assertRejected("SELECT id + 1 AS id FROM demo ORDER BY id", "ORDER BY");
    }

    @ParameterizedTest
    @CsvSource({"ASC, FIRST", "DESC, LAST"})
    void shouldAllowCompatibleNullOrderingAndDropTiebreakers(String direction, String nullOrdering) throws Throwable {
        activate(5, "main_id", "secondary_id");
        String prefix = "SELECT * FROM demo ORDER BY main_id " + direction + ", secondary_id " + direction
                + " NULLS " + nullOrdering;

        BoundSql actual = intercept(prefix + ", CASE WHEN status = 1 THEN 0 ELSE 1 END, other_id DESC LIMIT 100");

        assertEquals(prefix + " LIMIT 5", actual.getSql());
    }

    @Test
    void shouldRejectAnIncompatibleDynamicOrderAfterTheFirstBatch() throws Throwable {
        activate(5, "id");
        intercept("SELECT * FROM demo ORDER BY id");
        CursorContext.updateLastIds(new Object[]{3});
        CursorContext.get().setSqlRewritten(false);
        clearInvocations(executor);

        assertRejected("SELECT * FROM demo ORDER BY another_id", "ORDER BY");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECT * FROM", "SELECT * FROM demo; SELECT * FROM demo",
            "SELECT * FROM demo UNION ALL SELECT * FROM demo", "SELECT DISTINCT id FROM demo",
            "SELECT id, COUNT(*) FROM demo GROUP BY id", "SELECT id FROM demo GROUP BY id HAVING SUM(id) > 1",
            "SELECT COUNT(*) FROM demo", "SELECT COALESCE(SUM(id), 0) FROM demo", "SELECT AVG(id) FROM demo",
            "SELECT GROUP_CONCAT(id) FROM demo", "SELECT COUNT(*) OVER () FROM demo",
            "SELECT id FROM demo ORDER BY id, MAX(status)", "SELECT id FROM demo FETCH NEXT 2 ROWS ONLY",
            "UPDATE demo SET id = 1", "SELECT * FROM demo WHERE id = 'unterminated"})
    void shouldRejectUnsupportedTargetSqlBeforeExecution(String sql) throws Throwable {
        activate(5, "id");

        assertRejected(sql, "selectDemo");
    }

    @Test
    void shouldLeaveValidationOnlyProbeUnchangedAndStillRejectInvalidSql() throws Throwable {
        activate(5, "id");
        CursorContext.get().setValidationOnly(true);
        MappedStatement statement = statement("selectDemo", Object.class, "select * from demo order by id desc limit ?", "limit");
        BoundSql original = statement.getBoundSql(null);

        assertSame(original, intercept(statement, null));
        assertTrue(CursorContext.get().isDesc());
        assertFalse(CursorContext.get().isSqlRewritten());
        clearInvocations(executor);
        assertRejected("SELECT DISTINCT id FROM demo", "DISTINCT");
        assertRejected("SELECT * FROM demo ORDER BY other_id", "ORDER BY");

        CursorContext.get().setValidationOnly(false);
        assertEquals("SELECT * FROM demo ORDER BY id DESC LIMIT 5", intercept(statement, null).getSql());
        assertTrue(CursorContext.get().isSqlRewritten());
    }

    @Test
    void shouldIgnoreNonTargetQueriesIncludingCountProbes() throws Throwable {
        CursorContext.activate(new String[]{"id"}, new String[]{"id"}, 5, String.class, Object.class);
        MappedStatement count = statement("countDemo", Long.class, "SELECT COUNT(*) FROM demo");
        MappedStatement unrelated = statement("unrelatedDemo", Integer.class, "SELECT unsupported syntax");

        assertEquals("SELECT COUNT(*) FROM demo", intercept(count, null).getSql());
        assertEquals("SELECT unsupported syntax", intercept(unrelated, null).getSql());
        verify(executor).query(same(count), isNull(), same(RowBounds.DEFAULT), isNull());
        verify(executor).query(same(unrelated), isNull(), same(RowBounds.DEFAULT), isNull());
        assertFalse(CursorContext.get().isSqlRewritten());
        assertEquals(Arrays.asList(Long.class.getName(), Integer.class.getName()),
                new ArrayList<>(CursorContext.get().getSkippedResultTypes()));
        assertEquals("SELECT * FROM demo ORDER BY id ASC LIMIT 5", intercept("SELECT * FROM demo").getSql());
    }

    @Test
    void shouldNotParseIfCursorIsInactive() throws Throwable {
        MappedStatement statement = statement("unrelatedDemo", Object.class, "SELECT unsupported syntax");

        assertEquals("SELECT unsupported syntax", intercept(statement, null).getSql());
        verify(executor).query(same(statement), isNull(), same(RowBounds.DEFAULT), isNull());
    }

    @Test
    void shouldPreserveInnerUnionsAndAggregates() throws Throwable {
        activate(5, "t.id");
        CursorContext.updateLastIds(new Object[]{100L});
        String from = "SELECT t.id, (SELECT MAX(d.id) FROM demo d) AS max_id FROM "
                + "(SELECT id FROM demo WHERE id > 0 UNION ALL SELECT id FROM archive) t";

        assertEquals(from + " WHERE t.id > ? ORDER BY t.id ASC LIMIT 5", intercept(from + " LIMIT 10").getSql());
    }

    @Test
    void shouldBindDateAndOtherKeyValuesWithoutEmbeddingThem() throws Throwable {
        activate(21, "createTime", "score", "name");
        Date createdAt = new Date(1_700_000_001_123L);
        BigDecimal score = new BigDecimal("98.50");
        String name = "O'Brien?";
        CursorContext.updateLastIds(new Object[]{createdAt, score, name});
        MappedStatement statement = statement("selectDemo", Object.class, "SELECT * FROM demo WHERE status = 1");

        BoundSql actual = intercept(statement, null);

        assertEquals("SELECT * FROM demo WHERE status = 1 AND (create_time, score, name) > (?, ?, ?) "
                + "ORDER BY create_time ASC, score ASC, name ASC LIMIT 21", actual.getSql());
        assertEquals(Arrays.asList(createdAt, score, name), boundValues(actual));
        PreparedStatement ps = mock(PreparedStatement.class);
        new DefaultParameterHandler(statement, null, actual).setParameters(ps);
        verify(ps).setTimestamp(1, new Timestamp(createdAt.getTime()));
        verify(ps).setBigDecimal(2, score);
        verify(ps).setString(3, name);
    }

    @Test
    void shouldUseScalarComparisonForOneDescendingKey() throws Throwable {
        activate(5, "id");
        CursorContext.updateLastIds(new Object[]{500L});

        BoundSql actual = intercept("SELECT * FROM demo WHERE status = 1 ORDER BY id DESC");

        assertEquals("SELECT * FROM demo WHERE status = 1 AND id < ? ORDER BY id DESC LIMIT 5", actual.getSql());
        assertEquals(Collections.singletonList(500L), boundValues(actual));
    }

    @Test
    void shouldIncludeSameGroupNullAndReuseMainBindingWhenDescending() throws Throwable {
        activate(3, "main_id", "secondary_id");
        CursorContext.updateLastIds(new Object[]{10L, 20L});

        BoundSql actual = intercept("SELECT * FROM demo WHERE status = 1 OR status = 2 ORDER BY main_id DESC, secondary_id DESC");

        assertEquals("SELECT * FROM demo WHERE (status = 1 OR status = 2) AND (main_id < ? OR "
                + "(main_id = ? AND (secondary_id < ? OR secondary_id IS NULL))) ORDER BY main_id DESC, secondary_id DESC LIMIT 3",
                actual.getSql());
        assertEquals(Arrays.asList(10L, 10L, 20L), boundValues(actual));
    }

    @Test
    void shouldContinueWithinGroupAfterNullWhenAscending() throws Throwable {
        activate(3, "main_id", "secondary_id");
        CursorContext.updateLastIds(new Object[]{10L, null});

        BoundSql actual = intercept("SELECT * FROM demo WHERE status = 1 ORDER BY main_id ASC, secondary_id ASC");

        assertEquals("SELECT * FROM demo WHERE status = 1 AND (main_id > ? OR (main_id = ? AND secondary_id IS NOT NULL)) "
                + "ORDER BY main_id ASC, secondary_id ASC LIMIT 3", actual.getSql());
        assertEquals(Arrays.asList(10L, 10L), boundValues(actual));
    }

    @Test
    void shouldMoveToNextGroupAfterNullWhenDescending() throws Throwable {
        activate(3, "main_id", "secondary_id");
        CursorContext.updateLastIds(new Object[]{10L, 20L});
        CursorContext.updateLastIds(new Object[]{10L, null});

        BoundSql actual = intercept("SELECT * FROM demo ORDER BY main_id DESC, secondary_id DESC");

        assertEquals("SELECT * FROM demo WHERE main_id < ? ORDER BY main_id DESC, secondary_id DESC LIMIT 3", actual.getSql());
        assertEquals(Collections.singletonList(10L), boundValues(actual));
    }

    @Test
    void shouldNotTreatAnAllNullKeyAsTheFirstBatch() throws Throwable {
        activate(5, "id");
        CursorContext.updateLastIds(new Object[]{null});

        assertRejected("SELECT * FROM demo", "游标字段 id 不允许为 null");
    }

    @ParameterizedTest
    @ValueSource(strings = {"LIMIT ?", "LIMIT ? OFFSET ?", "LIMIT ?, ?", "LIMIT (? + ?)"})
    void shouldRemoveLimitAndOffsetBindings(String limiting) throws Throwable {
        activate(7, "id");
        CursorContext.updateLastIds(new Object[]{500});
        String[] properties = limiting.indexOf('?') == limiting.lastIndexOf('?')
                ? new String[]{"status", "limiting"} : new String[]{"status", "limiting", "other"};
        MappedStatement statement = statement("selectDemo", Object.class,
                "SELECT * FROM demo WHERE status = ? ORDER BY id " + limiting, properties);
        ParameterMapping status = statement.getBoundSql(null).getParameterMappings().get(0);

        BoundSql actual = intercept(statement, null);

        assertEquals("SELECT * FROM demo WHERE status = ? AND id > ? ORDER BY id ASC LIMIT 7", actual.getSql());
        assertEquals(2, actual.getParameterMappings().size());
        assertSame(status, actual.getParameterMappings().get(0));
        assertEquals(500, actual.getAdditionalParameter(actual.getParameterMappings().get(1).getProperty()));
    }

    @Test
    void shouldRestoreRetainedDynamicMappingsAndDropAllNestedParametersFromReplacedClauses() throws Throwable {
        activate(9, "t.id");
        CursorContext.updateLastIds(new Object[]{42L});
        Map<String, Object> input = new HashMap<>();
        input.put("ids", Arrays.asList(1, 2));
        input.put("limit", 40);
        String xml = "<script>"
                + "<bind name=\"__exportExcelCursor\" value=\"7\"/>"
                + "<bind name=\"unusedDynamic\" value=\"11\"/>"
                + "SELECT /* comment ? */ t.id, '?' AS q, 'a''b?999' AS esc, #{__exportExcelCursor} AS c "
                + "FROM (SELECT id, status FROM demo WHERE status = #{__exportExcelCursor} "
                + "ORDER BY COALESCE(id, #{limit}) LIMIT #{limit} OFFSET #{limit}) t "
                + "WHERE t.id IN <foreach collection=\"ids\" item=\"item\" open=\"(\" separator=\",\" close=\")\">#{item}</foreach> "
                + "OR t.status = #{__exportExcelCursor} ORDER BY t.id, "
                + "CASE WHEN t.status = #{limit} THEN (SELECT MAX(id) FROM demo WHERE id = #{limit}) ELSE #{limit} END "
                + "LIMIT (#{limit} + #{limit}) OFFSET (#{limit} + #{limit})</script>";
        SqlSource source = new XMLLanguageDriver().createSqlSource(configuration, xml, Map.class);
        MappedStatement statement = statement("selectDemo", Object.class, source);

        BoundSql actual = intercept(statement, input);

        assertEquals("SELECT t.id, '?' AS q, 'a''b?999' AS esc, ? AS c FROM "
                + "(SELECT id, status FROM demo WHERE status = ? ORDER BY COALESCE(id, ?) LIMIT ? OFFSET ?) t "
                + "WHERE (t.id IN (?, ?) OR t.status = ?) AND t.id > ? ORDER BY t.id ASC LIMIT 9", actual.getSql());
        assertEquals(Arrays.asList(7, 7, 40, 40, 40, 1, 2, 7, 42L), boundValues(actual));
        assertSame(input, actual.getParameterObject());
        assertEquals(11, actual.getAdditionalParameter("unusedDynamic"));
        assertEquals(7, actual.getAdditionalParameter("__exportExcelCursor"));
    }

    @Test
    void shouldPreservePlaceholdersInRetainedCteAndSubqueriesInTextualOrder() throws Throwable {
        activate(5, "id");
        CursorContext.updateLastIds(new Object[]{50});
        MappedStatement statement = statement("selectDemo", Object.class, "WITH raw AS (SELECT id FROM demo WHERE id > ?) "
                + "SELECT id, (SELECT COUNT(*) FROM demo WHERE id = ?) AS c FROM raw WHERE id IN "
                + "(SELECT id FROM archive WHERE id > ? ORDER BY id LIMIT ? OFFSET ?) ORDER BY id, ? LIMIT ?",
                "cte", "projection", "subquery", "innerLimit", "innerOffset", "discardOrder", "discardLimit");
        List<ParameterMapping> originalMappings = statement.getBoundSql(null).getParameterMappings();

        BoundSql actual = intercept(statement, null);

        assertEquals(6, actual.getParameterMappings().size());
        for (int i = 0; i < 5; i++) {
            assertSame(originalMappings.get(i), actual.getParameterMappings().get(i));
        }
        assertEquals(50, actual.getAdditionalParameter(actual.getParameterMappings().get(5).getProperty()));
        assertTrue(actual.getSql().endsWith("WHERE id IN (SELECT id FROM archive WHERE id > ? ORDER BY id LIMIT ? OFFSET ?) "
                + "AND id > ? ORDER BY id ASC LIMIT 5"));
    }

    @Test
    void shouldNotReintroduceDiscardedLegacyParameterMapBindings() throws Throwable {
        activate(5, "id");
        ParameterMapping limit = new ParameterMapping.Builder(configuration, "limit", int.class).build();
        ParameterMap legacyMap = new ParameterMap.Builder(configuration, "legacyMap", Map.class,
                Collections.singletonList(limit)).build();
        ResultMap results = new ResultMap.Builder(configuration, "result", Object.class, Collections.emptyList()).build();
        MappedStatement statement = new MappedStatement.Builder(configuration, "selectDemo",
                parameter -> new BoundSql(configuration, "SELECT * FROM demo LIMIT ?", Collections.emptyList(), parameter),
                SqlCommandType.SELECT).parameterMap(legacyMap).resultMaps(Collections.singletonList(results)).build();

        BoundSql actual = intercept(statement, Collections.singletonMap("limit", 20));

        assertEquals("SELECT * FROM demo ORDER BY id ASC LIMIT 5", actual.getSql());
        assertTrue(actual.getParameterMappings().isEmpty());
    }

    @Test
    void shouldKeepJdbcBindingOffsetsAcrossLexerBuffers() throws Throwable {
        activate(5, "id");
        String text = String.join("", Collections.nCopies(4500, "?字"));
        String original = "SELECT '" + text + "' AS text,\n\t id FROM demo WHERE status = ? LIMIT ?";
        MappedStatement statement = statement("selectDemo", Object.class, original, "status", "limit");

        BoundSql actual = intercept(statement, null);

        assertEquals("SELECT '" + text + "' AS text, id FROM demo WHERE status = ? ORDER BY id ASC LIMIT 5", actual.getSql());
        assertEquals(Collections.singletonList("status"), actual.getParameterMappings().stream()
                .map(ParameterMapping::getProperty).collect(Collectors.toList()));
    }

    @Test
    void shouldRejectParameterMismatchesEvenForDiscardedClausesAndValidationOnly() throws Throwable {
        activate(5, "id");
        assertRejected("SELECT * FROM demo LIMIT ?", "ParameterMapping");
        assertRejected("SELECT * FROM demo WHERE id = ?1", "ParameterMapping", "id");
        assertRejected("SELECT * FROM demo ORDER BY id", "ParameterMapping", "extra");
        CursorContext.get().setValidationOnly(true);
        assertRejected("SELECT * FROM demo WHERE id = ?", "ParameterMapping");
    }

    private void activate(int limit, String... columns) {
        CursorContext.activate(columns, columns, limit, Object.class, Void.class);
    }

    private void assertRejected(String sql, String message, String... properties) {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> intercept(statement("selectDemo", Object.class, sql, properties), null));
        assertTrue(ex.getMessage().contains(message), ex.getMessage());
        assertFalse(CursorContext.get().isSqlRewritten());
        verifyNoInteractions(executor);
    }

    private List<Object> boundValues(BoundSql sql) {
        return sql.getParameterMappings().stream().map(mapping -> {
            String property = mapping.getProperty();
            if (sql.hasAdditionalParameter(property)) {
                return sql.getAdditionalParameter(property);
            }
            assertNotNull(sql.getParameterObject(), property);
            return configuration.newMetaObject(sql.getParameterObject()).getValue(property);
        }).collect(Collectors.toList());
    }

    private MappedStatement statement(String id, Class<?> type, String sql, String... properties) {
        List<ParameterMapping> mappings = Arrays.stream(properties)
                .map(property -> new ParameterMapping.Builder(configuration, property, Object.class).build())
                .collect(Collectors.toList());
        BoundSql boundSql = new BoundSql(configuration, sql, mappings, null);
        return statement(id, type, parameter -> boundSql);
    }

    private MappedStatement statement(String id, Class<?> type, SqlSource source) {
        ResultMap resultMap = new ResultMap.Builder(configuration, id + "Result", type, Collections.emptyList()).build();
        return new MappedStatement.Builder(configuration, id, source, SqlCommandType.SELECT)
                .resultMaps(Collections.singletonList(resultMap)).build();
    }

    private BoundSql intercept(String sql) throws Throwable {
        return intercept(statement("selectDemo", Object.class, sql), null);
    }

    private BoundSql intercept(MappedStatement statement, Object parameter) throws Throwable {
        List<BoundSql> observed = new ArrayList<>();
        doAnswer(invocation -> {
            MappedStatement actual = invocation.getArgument(0);
            observed.add(actual.getBoundSql(invocation.getArgument(1)));
            return Collections.emptyList();
        }).when(executor).query(any(MappedStatement.class), any(), eq(RowBounds.DEFAULT), isNull());
        Method query = Executor.class.getMethod("query", MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class);
        interceptor.intercept(new Invocation(executor, query, new Object[]{statement, parameter, RowBounds.DEFAULT, null}));
        assertEquals(1, observed.size());
        return observed.get(0);
    }
}
