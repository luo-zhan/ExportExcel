package io.github.luozhan.excel.cursor.integration;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 游标分页集成测试用Mapper
 */
@Mapper
public interface CursorDemoMapper {

    @Select("SELECT id, name, age FROM demo")
    List<CursorDemoVO> selectAll();

    String NULLABLE_CURSOR_SQL = "SELECT main_id, secondary_id FROM ("
            + "SELECT 3 AS main_id, 30 AS secondary_id UNION ALL "
            + "SELECT 3, 20 UNION ALL SELECT 3, CAST(NULL AS INTEGER) UNION ALL "
            + "SELECT 2, 10 UNION ALL SELECT 2, 0 UNION ALL SELECT 2, CAST(NULL AS INTEGER) UNION ALL "
            + "SELECT 1, CAST(NULL AS INTEGER)) t";

    @Select(NULLABLE_CURSOR_SQL + " ORDER BY main_id DESC, secondary_id DESC")
    List<CursorExportIntegrationTest.NullableCursorVO> selectNullableCursorDescending();

    @Select(NULLABLE_CURSOR_SQL + " ORDER BY main_id ASC, secondary_id ASC")
    List<CursorExportIntegrationTest.NullableCursorVO> selectNullableCursorAscending();

    @Select("SELECT created_at, id FROM ("
            + "SELECT TIMESTAMP '2025-01-02 10:30:00.123' AS created_at, 4 AS id, 1 AS active UNION ALL "
            + "SELECT TIMESTAMP '2025-01-02 10:30:00.123', 3, 1 UNION ALL "
            + "SELECT TIMESTAMP '2025-01-01 10:30:00.456', 2, 1 UNION ALL "
            + "SELECT TIMESTAMP '2025-01-01 10:30:00.123', 1, 1 UNION ALL "
            + "SELECT TIMESTAMP '2025-01-02 10:30:00.123', 5, 0) t WHERE active = #{active} "
            + "ORDER BY created_at DESC, id DESC, CASE WHEN id = #{first} THEN 0 ELSE 1 END "
            + "LIMIT #{originalLimit} OFFSET #{originalOffset}")
    List<CursorExportIntegrationTest.DatedCursorVO> selectDatedCursor(
            @Param("active") int active, @Param("first") int first,
            @Param("originalLimit") int originalLimit, @Param("originalOffset") int originalOffset);

    @Select("SELECT main_id, secondary_id FROM (SELECT 3 AS main_id, 30 AS secondary_id UNION ALL "
            + "SELECT 3, 30 UNION ALL SELECT 2, 20) t ORDER BY main_id DESC, secondary_id DESC")
    List<CursorExportIntegrationTest.NullableCursorVO> selectDuplicateCursor();

    @Select("SELECT id, name, age FROM cursor_table_that_does_not_exist UNION ALL SELECT id, name, age FROM demo")
    List<CursorDemoVO> selectUnsupportedUnion();
}
