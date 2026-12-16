package io.github.luozhan.excel.demo;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.luozhan.excel.core.ExportAsyncMode;
import io.github.luozhan.excel.core.ExportExcel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/**
 * 模拟数据导出 Demo 接口。
 * <p>
 * 两个接口都是「同一个查询方法」的两种导出方式，区别只在 {@code async} 属性：
 * <ul>
 *     <li>{@code /demo/sync/export}：同步导出，浏览器等待文件生成后直接下载；</li>
 *     <li>{@code /demo/async/export}：异步导出，立即返回任务ID，后台分批生成文件并刷新进度。</li>
 * </ul>
 * 每次查询都会 sleep 200ms 模拟数据库慢查询，方便观察分批与进度效果。
 *
 * @author luozhan
 * @since 2026-12-04
 */
@RestController
@RequestMapping("/demo")
public class DemoExportController {

    /**
     * 模拟总数据量
     */
    static final int TOTAL_ROWS = 5000;

    /**
     * 每批查询模拟耗时（毫秒）
     */
    static final long QUERY_COST_MILLIS = 200L;

    private final List<DemoRow> rows = DemoData.generate(TOTAL_ROWS);

    /**
     * 同步导出：直接把文件流写回浏览器。
     * <p>
     * 分页入参使用 MyBatis-Plus 的具体类型 {@link Page}（而不是接口 {@code IPage}）：
     * 启用 Spring Data Web 的项目会把未加注解的接口类型入参当成 Projection 参数代理，导致分页参数失效。
     */
    @GetMapping("/sync")
    @ExportExcel(fileName = "模拟数据-同步导出", batchSize = 200, limit = 20000)
    public IPage<DemoRow> sync(Page<DemoRow> page) {
        return query(page);
    }

    /**
     * 异步导出：立即返回任务ID，后台分批查询并写文件，前端轮询进度。
     */
    @GetMapping("/async")
    @ExportExcel(fileName = "模拟数据-异步导出", batchSize = 200, limit = 20000, async = ExportAsyncMode.ASYNC)
    public IPage<DemoRow> async(Page<DemoRow> page) {
        return query(page);
    }

    /**
     * 模拟分页查询：sleep 模拟 DB 耗时，并把总数写回分页对象（相当于分页插件的 count 结果，异步导出用它算进度）。
     */
    private IPage<DemoRow> query(Page<DemoRow> page) {
        sleepForQuery();
        long current = Math.max(page.getCurrent(), 1L);
        long size = page.getSize() > 0 ? page.getSize() : TOTAL_ROWS;
        int from = (int) Math.min((current - 1) * size, TOTAL_ROWS);
        int to = (int) Math.min(from + size, TOTAL_ROWS);
        page.setRecords(new ArrayList<>(rows.subList(from, to)));
        page.setTotal(TOTAL_ROWS);
        return page;
    }

    private void sleepForQuery() {
        try {
            Thread.sleep(QUERY_COST_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
