package io.github.luozhan.excel.paramhandle.rsp;

/**
 * 导出结果总数提取器。
 * <p>
 * 异步导出需要「导出总条数」计算进度，分页结果对象通常会携带总数。
 * 内置的分页数据转换器会实现本接口，如 Spring Data 的 {@code Page#getTotalElements()}。
 * 自定义返回类型（如统一响应体包着分页对象）可实现本接口并注册为 Spring Bean 以支持进度计算。
 *
 * @author luozhan
 * @since 2026-12-04
 */
public interface ExcelTotalAware {

    /**
     * 提取结果对象中的总条数。
     *
     * @param result 接口方法返回的原始结果（未经 ResponseBodyAdvice 之外的转换）
     * @return 总条数，无法识别时返回 -1
     */
    long total(Object result);
}
