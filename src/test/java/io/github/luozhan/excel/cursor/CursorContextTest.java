package io.github.luozhan.excel.cursor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link CursorContext} ThreadLocal 生命周期测试
 */
class CursorContextTest {

    @AfterEach
    void cleanup() {
        CursorContext.clear();
    }

    @Test
    @DisplayName("未激活时isActive为false")
    void shouldBeInactiveByDefault() {
        assertFalse(CursorContext.isActive());
        assertNull(CursorContext.get());
    }

    @Test
    @DisplayName("激活后可获取正确状态")
    void shouldActivateCursorModeCorrectly() {
        CursorContext.activate(new String[]{"id"}, new String[]{"id"}, 1000, DemoVo.class, Void.class);

        assertTrue(CursorContext.isActive());
        CursorState state = CursorContext.get();
        assertNotNull(state);
        assertArrayEquals(new String[]{"id"}, state.getDbColumns());
        assertArrayEquals(new String[]{"id"}, state.getVoFieldNames());
        assertEquals(1000, state.getBatchSize());
        assertArrayEquals(new Object[]{null}, state.getLastIds());
        assertEquals(DemoVo.class, state.getVoClass());
        assertEquals(Void.class, state.getEntityClass());
    }

    @Test
    @DisplayName("支持表别名字段与VO字段名分离")
    void shouldSupportTableAliasField() {
        CursorContext.activate(new String[]{"t.id"}, new String[]{"id"}, 500, DemoVo.class, Void.class);

        CursorState state = CursorContext.get();
        assertArrayEquals(new String[]{"t.id"}, state.getDbColumns());
        assertArrayEquals(new String[]{"id"}, state.getVoFieldNames());
        assertEquals(500, state.getBatchSize());
    }

    @Test
    @DisplayName("多字段复合游标可正确激活")
    void shouldActivateMultiFieldCursorMode() {
        CursorContext.activate(
                new String[]{"create_time", "id"},
                new String[]{"createTime", "id"},
                200, DemoVo.class, Void.class);

        CursorState state = CursorContext.get();
        assertArrayEquals(new String[]{"create_time", "id"}, state.getDbColumns());
        assertArrayEquals(new String[]{"createTime", "id"}, state.getVoFieldNames());
        assertArrayEquals(new Object[]{null, null}, state.getLastIds());
    }

    @Test
    @DisplayName("updateLastIds正确更新")
    void shouldUpdateLastIds() {
        CursorContext.activate(new String[]{"id"}, new String[]{"id"}, 1000, DemoVo.class, Void.class);

        CursorContext.updateLastIds(new Object[]{100L});
        assertArrayEquals(new Object[]{100L}, CursorContext.get().getLastIds());

        CursorContext.updateLastIds(new Object[]{999L});
        assertArrayEquals(new Object[]{999L}, CursorContext.get().getLastIds());
    }

    @Test
    @DisplayName("多字段updateLastIds按位置更新")
    void shouldUpdateMultiFieldLastIds() {
        CursorContext.activate(
                new String[]{"create_time", "id"},
                new String[]{"createTime", "id"},
                500, DemoVo.class, Void.class);

        CursorContext.updateLastIds(new Object[]{"2026-06-08 10:00:00", 42L});
        assertArrayEquals(new Object[]{"2026-06-08 10:00:00", 42L}, CursorContext.get().getLastIds());
    }

    @Test
    @DisplayName("副游标 null 应覆盖上一批的非空值")
    void shouldReplaceSecondaryCursorWithNull() {
        CursorContext.activate(new String[]{"main_id", "secondary_id"},
                new String[]{"mainId", "secondaryId"}, 2, DemoVo.class, Void.class);
        CursorContext.updateLastIds(new Object[]{10L, 20L});

        CursorContext.updateLastIds(new Object[]{10L, null});

        assertArrayEquals(new Object[]{10L, null}, CursorContext.get().getLastIds());
    }

    @Test
    @DisplayName("批次游标应来自最后一条记录，包括 null")
    void shouldExtractCompleteCursorFromLastRecord() {
        CursorMetadata metadata = new CursorMetadataResolver().resolve(CursorRow.class);

        Object[] lastIds = metadata.extractLastIds(new CursorRow(9L, null));

        assertArrayEquals(new Object[]{9L, null}, lastIds);
    }

    @Test
    @DisplayName("已更新的全 null 游标与首次查询可区分")
    void shouldDistinguishAllNullKeyFromInitialState() {
        CursorContext.activate(new String[]{"main_id", "secondary_id"},
                new String[]{"mainId", "secondaryId"}, 2, DemoVo.class, Void.class);
        assertFalse(CursorContext.get().isLastIdsSet());

        CursorContext.updateLastIds(new Object[]{null, null});

        assertTrue(CursorContext.get().isLastIdsSet());
        assertArrayEquals(new Object[]{null, null}, CursorContext.get().getLastIds());
    }

    @Test
    void shouldKeepValidationOnlyScopedToActivation() {
        CursorContext.activate(new String[]{"id"}, new String[]{"id"}, 3, DemoVo.class, Void.class);
        assertFalse(CursorContext.get().isValidationOnly());
        CursorContext.get().setValidationOnly(true);
        assertTrue(CursorContext.get().isValidationOnly());

        CursorContext.clear();
        CursorContext.activate(new String[]{"id"}, new String[]{"id"}, 3, DemoVo.class, Void.class);
        assertFalse(CursorContext.get().isValidationOnly());
    }

    @Test
    void shouldRejectNonPositiveSqlLimit() {
        assertThrows(IllegalArgumentException.class,
                () -> CursorContext.activate(new String[]{"id"}, new String[]{"id"}, 0, DemoVo.class, Void.class));
    }

    @Test
    @DisplayName("updateLastIds长度不一致时抛异常")
    void shouldRejectMismatchedLastIdsLength() {
        CursorContext.activate(
                new String[]{"create_time", "id"},
                new String[]{"createTime", "id"},
                500, DemoVo.class, Void.class);

        assertThrows(IllegalArgumentException.class,
                () -> CursorContext.updateLastIds(new Object[]{"only-one-value"}));
    }

    @Test
    @DisplayName("clear后恢复未激活状态")
    void shouldClearContext() {
        CursorContext.activate(new String[]{"id"}, new String[]{"id"}, 1000, DemoVo.class, Void.class);
        CursorContext.updateLastIds(new Object[]{500L});

        CursorContext.clear();

        assertFalse(CursorContext.isActive());
        assertNull(CursorContext.get());
    }

    @Test
    @DisplayName("未激活时updateLastIds不抛异常")
    void shouldNotThrowWhenUpdateWithoutActivation() {
        assertDoesNotThrow(() -> CursorContext.updateLastIds(new Object[]{100L}));
    }

    @Test
    @DisplayName("激活时dbColumns为空抛异常")
    void shouldRejectEmptyDbColumns() {
        assertThrows(IllegalArgumentException.class,
                () -> CursorContext.activate(new String[0], new String[0], 100, DemoVo.class, Void.class));
    }

    @Test
    @DisplayName("激活时voFieldNames与dbColumns长度不一致抛异常")
    void shouldRejectMismatchedActivationLengths() {
        assertThrows(IllegalArgumentException.class,
                () -> CursorContext.activate(new String[]{"id", "name"}, new String[]{"id"}, 100, DemoVo.class, Void.class));
    }

    private static class CursorRow {
        @CursorField(order = 0)
        private final Long mainId;

        @CursorField(order = 1)
        private final Long secondaryId;

        private CursorRow(Long mainId, Long secondaryId) {
            this.mainId = mainId;
            this.secondaryId = secondaryId;
        }
    }

    /**
     * 仅用于测试的占位 VO 类型
     */
    private static class DemoVo {
    }
}
