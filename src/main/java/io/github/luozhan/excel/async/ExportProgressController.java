package io.github.luozhan.excel.async;

import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.Map;

/**
 * 异步导出任务进度与下载接口（组件自动注册）。
 * <ul>
 *     <li>{@code GET /export-excel/progress/{taskId}}：查询任务状态与进度（已导出 / 总数）</li>
 *     <li>{@code GET /export-excel/download/{taskId}}：任务成功后下载文件</li>
 * </ul>
 * 两个接口都会经过应用自身的过滤器/安全框架，请按需在网关或安全配置中放行。
 *
 * @author luozhan
 * @since 2026-12-04
 */
@RestController
@RequestMapping(ExportTask.BASE_PATH)
public class ExportProgressController {

    private final ExportTaskService taskService;

    private final ExportTaskOwnerResolver ownerResolver;

    public ExportProgressController(ExportTaskService taskService, ExportTaskOwnerResolver ownerResolver) {
        this.taskService = taskService;
        this.ownerResolver = ownerResolver;
    }

    /**
     * 查询导出进度：{@code progress = exportedRows / totalRows}，总条数未知时为 null。
     */
    @GetMapping("/progress/{taskId}")
    public ResponseEntity<?> progress(@PathVariable("taskId") String taskId, HttpServletRequest request) {
        ExportTaskInfo info = taskService.getInfo(taskId, ownerResolver.resolve(request, false));
        if (info == null) {
            return notFound();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(info);
    }

    /**
     * 下载导出文件：任务未成功时返回 404/409 与原因，避免前端拿到残缺文件。
     */
    @GetMapping("/download/{taskId}")
    public ResponseEntity<?> download(@PathVariable("taskId") String taskId, HttpServletRequest request) throws IOException {
        ExportTaskInfo info = taskService.getInfo(taskId, ownerResolver.resolve(request, false));
        if (info == null) {
            return notFound();
        }
        if (info.getStatus() != ExportTaskStatus.SUCCESS) {
            String reason = info.getErrorMessage() == null ? "" : "，原因：" + info.getErrorMessage();
            return ResponseEntity.status(HttpStatus.CONFLICT).cacheControl(CacheControl.noStore())
                    .body(message("导出任务尚未完成，当前状态：" + info.getStatus() + reason));
        }
        InputStream inputStream = taskService.openDownloadStream(taskId);
        if (inputStream == null) {
            return notFound();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(info.getContentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment;filename=" + info.getFileName())
                .body(new InputStreamResource(inputStream));
    }

    private static ResponseEntity<?> notFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(CacheControl.noStore())
                .body(message("导出任务不存在或已过期"));
    }

    private static Map<String, String> message(String message) {
        return Collections.singletonMap("message", message);
    }
}
