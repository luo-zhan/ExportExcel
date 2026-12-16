# Export Excel

![Java](https://img.shields.io/badge/Java-1.8+-orange?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-2.7.x-6DB33F?logo=springboot&logoColor=white)
![Apache Fesod](https://img.shields.io/badge/Apache%20Fesod-2.0.1--incubating-blue?logo=apache&logoColor=white)
![Maven](https://img.shields.io/badge/Maven-Build-C71A36?logo=apachemaven&logoColor=white)
![License](https://img.shields.io/badge/License-Apache%20License%202.0-blue)

<p align="center">
  <img src="./assets/readme/hero.svg" width="900" alt="Export Excel：在现有查询接口加 @ExportExcel 注解，前端 URL 追加 /export 即可零侵入导出为 Excel">
</p>

基于 [Apache Fesod](https://github.com/apache/fesod) 的 Spring Boot Excel 导出组件。在现有查询接口上添加 `@ExportExcel`
，前端把原 URL 改为 `/export` 后缀即可触发导出，无需改动业务代码。

## 特性

- **注解驱动**：Controller 方法标注 `@ExportExcel` 即可启用导出
- **零侵入**：前端在原有 URL 后追加 `/export`，无需新增接口
- **分批流式导出**：自动识别分页参数，分批查询并流式写入 Excel，内存占用低
- **自适应列宽**：根据表头和单元格内容自动调整列宽
- **多框架支持**：返回类型支持 `List`、MyBatis-Plus `IPage`、Spring Data `Page`；入参分页支持 MyBatis-Plus `IPage` 及自定义分页
  DTO
- **复用 Swagger 注解**：支持读取 `@ApiModelProperty` 或 `@Schema` 作为列名，减少重复配置
- **游标分页**：支持单字段 / 多字段复合游标分页，自动改写 SQL，避免深分页问题
- **异步导出（可选）**：一键切换为「返回任务ID + 后台生成文件 + 进度轮询」，彻底避免大数据量导出时的长连接超时
- **可扩展**：支持自定义响应转换器、分页参数处理器、单元格写处理器、数据转换器

## 环境要求

- JDK 1.8+
- Spring Boot 2.7.x（`spring-boot-starter-web`）
- 游标分页导出需要 MyBatis

## 快速开始

### 1. 引入依赖

```xml
<dependency>
    <groupId>io.github.luo-zhan</groupId>
    <artifactId>export-excel</artifactId>
  <version>1.4.1</version>
</dependency>
```


### 2. 在 VO 上配置列名

使用 `@ExcelProperty` 声明导出的列名（用法与 EasyExcel 一致）：

```java
public class DemoVO {

    @ExcelProperty("员工姓名")
    private String name;

    @ExcelProperty("年龄")
    private Integer age;

    @ExcelIgnore
    private BigDecimal income; // 不需要导出
}
```

忽略的字段较多时，也可以在类上标记 `@ExcelIgnoreUnannotated`，只导出带有 `@ExcelProperty` 的字段。

#### 复用 Swagger 注解配置列名

如果 VO 已使用 Swagger 注解，可将 `@ExcelProperty` 留空，组件会自动读取 `@ApiModelProperty#value` 或
`@Schema#description/title` 作为列名：

```java

@ExcelIgnoreUnannotated
public class DemoVO {

    @ExcelProperty
    @ApiModelProperty("员工姓名")
    private String name;

    @ExcelProperty
    @Schema(description = "年龄")
    private Integer age;
}
```

优先级：`@ExcelProperty.value` > Swagger 注解 > 字段名。

### 3. 接口上标注 @ExportExcel

```java

@GetMapping("/page")
@ExportExcel
public IPage<DemoVO> page(IPage<DemoVO> pageRequest, QueryDTO query) {
    return demoService.list(pageRequest, query);
}
```

### 4. 前端触发导出

在原查询接口 URL 后加上 `/export`：

```
GET /page/export
```

可通过 `fileName` 请求参数指定导出文件名（不需要 `.xlsx` 后缀）：

```
GET /page/export?fileName=员工数据报表
```

## 注解参数

`@ExportExcel` 支持以下参数：

| 参数          | 说明                                           | 默认值        |
|-------------|----------------------------------------------|------------|
| `fileName`  | 导出文件名，会被 URL 参数 `fileName` 覆盖                | `"导出数据"`   |
| `sheetName` | Sheet 名称                                     | `"sheet1"` |
| `limit`     | 导出数据量上限，超过时抛异常终止（分批导出会在 Sheet 内写入终止提示）       | `10000`    |
| `batchSize` | 分批查询时每批数量，仅在方法有分页参数或启用游标分页时生效                | `1000`     |
| `type`      | 已弃用，仅保留用于兼容旧版本配置，实际导出统一为 XLSX | `EXCEL`    |
| `async`     | 异步导出模式：`GLOBAL` 跟随全局配置、`SYNC` 强制同步、`ASYNC` 强制异步（详见下文「异步导出」） | `GLOBAL`   |

> 数据量较大时建议启用下面的「游标分页」，避免深分页问题。
>
> 分页入参请使用**具体类型**（如 MyBatis-Plus 的 `Page`）。若声明为接口 `IPage`，启用 Spring Data Web 的项目会把它当作
> Projection 参数代理（backing map 为 `HashMap`），分页参数与 `total` 的行为不可控。

## 游标分页导出（推荐大数据量场景）

传统偏移量分页（`LIMIT x OFFSET y`）在深分页时性能差，且可能出现数据重复或遗漏。本组件提供零侵入的游标分页方案：**在 VO
字段上标注 `@CursorField` 即可**；若 Mapper 实际返回类型与 VO 不一致，再额外标注 `@CursorEntity`。

### 启用方式

```java
public class UserVO {

    @CursorField
    private Long id;

    @ExcelProperty("姓名")
    private String name;
}
```

Controller 方法无需特殊代码，组件会自动添加游标条件，由 MyBatis 绑定上一批的末行键。以 `batchSize = 1000`、原查询无 `WHERE` 为例：

```sql
-- 首次查询
SELECT ... FROM user
ORDER BY id ASC LIMIT 1001

-- 后续查询
SELECT ... FROM user
WHERE id > ?
ORDER BY id ASC LIMIT 1001
```

### 指定数据库列名 / 表别名前缀

当 VO 字段名与数据库列名不一致，或多表查询需要表别名时，通过 `value` 显式指定：

```java
public class UserVO {

    @CursorField("t.id")
    private Long id;
}
```

留空时默认使用 VO 字段名并自动驼峰转下划线（如 `createTime` → `create_time`）。

### 多字段复合游标

多个字段同时标注 `@CursorField`，并通过 `order` 声明元组顺序，可组成复合游标：

```java
public class UserVO {

    @CursorField(value = "create_time", order = 0)
    private Date createTime;

    @CursorField(value = "id", order = 1)
    private Long id;
}
```

以 `batchSize = 1000`、无原始条件为例：

```sql
-- 首次查询
SELECT ... FROM user
ORDER BY create_time ASC, id ASC LIMIT 1001

-- 后续查询
SELECT ... FROM user
WHERE (create_time, id) > (?, ?)
ORDER BY create_time ASC, id ASC LIMIT 1001
```

游标值（包括日期）由 MyBatis 绑定。每批多读一条，用于检查批次边界是否重复及判断是否还有下一批；每批最多写出 `batchSize` 条。

### 排序要求

- 原 SQL 无 `ORDER BY` 时，按全部声明字段升序排序。
- 有 `ORDER BY` 时，前几项必须按声明顺序列出完整游标，方向统一为 `ASC` 或 `DESC`。完整游标之后的排序项不参与翻页，会被移除。
- 不支持混合方向、偏离默认顺序的空值排序、顶层集合查询（如 `UNION`）或顶层聚合；不支持的目标 SQL 会在执行前报错。

### VO 与 Mapper 返回类型不一致

如果 Mapper 返回 `UserDO`，Service 再转成 `UserVO`，需要在 `UserVO` 上标注 `@CursorEntity` 指定真实返回类型：

```java

@CursorEntity(UserDO.class)
public class UserVO {
    @CursorField
    private Long id;
}
```

### 注意事项

- 游标字段应有对应索引，字段组合必须在**最终查询结果**中唯一。运行时重复检查只作防护，不能替代数据库约束。
- 主游标非空；仅双字段游标允许副字段为 `NULL`，同一个主值下最多一条。采用 MySQL/H2 默认顺序（升序 `NULL` 在前，降序在后）。
- 仅在导出场景生效，普通 API 调用零影响
- 需要项目已配置 MyBatis（`SqlSessionFactory`）；未配置时自动降级为传统分页

## 异步导出（可选，避免长连接超时）

同步导出会让浏览器一直等待文件生成，数据量大时容易触发网关超时。开启异步导出后，导出接口**立即返回任务ID**，后台线程完成查询与写文件，前端轮询进度、完成后再下载。

### 开启方式

全局开启（默认关闭，保持原有同步文件流行为）：

```yaml
export:
  excel:
    async: true
```

也可以按接口覆盖全局配置：

```java
@GetMapping("/page")
@ExportExcel(async = ExportAsyncMode.ASYNC)   // 当前接口强制异步
public IPage<DemoVO> page(IPage<DemoVO> pageRequest, QueryDTO query) {
    return demoService.list(pageRequest, query);
}
```

`ExportAsyncMode.SYNC` 则用于在全局异步时让某个接口继续返回文件流。

### 接口行为

触发方式不变，仍然是原 URL 追加 `/export`，但响应体变为任务信息（同时包含轮询与下载地址）：

```json
{
  "taskId": "8f1d2c3b4a5e6f708192a3b4c5d6e7f8",
  "status": "PENDING",
  "fileName": "导出数据-20261204153012345.xlsx",
  "contentType": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
  "totalRows": -1,
  "exportedRows": 0,
  "progress": null,
  "downloadUrl": "/export-excel/download/8f1d2c3b4a5e6f708192a3b4c5d6e7f8",
  "progressUrl": "/export-excel/progress/8f1d2c3b4a5e6f708192a3b4c5d6e7f8",
  "errorMessage": null,
  "createTime": 1764833412345,
  "costMillis": 0
}
```

组件自动注册两个接口：

| 接口 | 说明 |
| --- | --- |
| `GET /export-excel/progress/{taskId}` | 任务状态与进度：`progress = exportedRows / totalRows`（0~1），总数未知时为 `null` |
| `GET /export-excel/download/{taskId}` | 任务成功后下载文件；任务尚未成功时返回 409 |

进度查询和下载都只允许任务提交者。不属于当前身份、已过期或不存在的任务一律返回 404。默认使用 Servlet 登录身份；匿名导出绑定提交会话，轮询和下载需携带同一会话。宿主可注册自定义 `ExportTaskOwnerResolver`（例如同时纳入租户和用户 ID）；多租户身份不全局唯一时需要自定义，不能只用用户名。

任务状态：`PENDING` → `RUNNING` → `SUCCESS` / `FAILED`。每批写入后刷新进度，文件流成功关闭后才对外发布 `SUCCESS`。

### 总数与进度

- **有分页入参**（`IPage` / `Page`）：首次查询开启 count 拿到总数（MyBatis-Plus 以 `total >= 0` 判定是否 count），
  统计完成后立即关闭 count，后续批次不受影响；
- **游标分页 + 有分页入参**：先用 `LIMIT 1` 的探针查询拿总数（此时 SQL 尚未被游标改写，count 结果准确）；
- **游标分页 + 无分页入参**（纯游标）：在不改写业务 SQL 的前提下无法得到总数，`totalRows` 为 -1、`progress` 为 `null`，
  前端可改用 `exportedRows` 展示已导出条数；
- **全量 `List` 导出**：查询完成后以列表大小作为总数。

### 配置项

| 配置 | 说明 | 默认值 |
| --- | --- | --- |
| `export.excel.async` | 全局异步开关 | `false` |
| `export.excel.timeout` | 任务超时时间，超时置为 FAILED 并中断执行线程 | `30m` |
| `export.excel.task-ttl` | 任务与文件保留时长，过期自动清理 | `24h` |
| `export.excel.storage-dir` | 文件存储目录 | `${java.io.tmpdir}/export-excel` |
| `export.excel.core-pool-size` / `max-pool-size` / `queue-capacity` | 异步线程池参数 | `2` / `4` / `200` |
| `export.excel.max-tasks` | 单实例登记上限，包括 TTL 内已完成的任务 | `1000` |
| `export.excel.sweep-interval` | 超时与过期巡检间隔 | `30s` |

线程池在首次提交任务时初始化。默认本地文件目录由组件独占：重启后仍按 TTL 清理遗留文件，不会恢复已丢失的任务登记。

### 数据权限与上下文透传

如果项目通过 AOP 在请求线程查询数据权限并写入 ThreadLocal（接口内部再从上下文取权限拼 SQL），异步导出必须把这段上下文带到任务线程，
否则后台查询拿不到权限：轻则抛异常，重则静默越权导出全量数据。

组件会把容器内所有 `TaskDecorator` Bean 组合后应用到导出线程池，且它的 `decorate()` 在**提交任务的请求线程**执行，
因此可以在 `decorate()` 中捕获 ThreadLocal 并在任务线程还原：

```java
@Bean
public TaskDecorator dataPermissionTaskDecorator() {
    return runnable -> {
        DataScope scope = DataScopeContext.get();   // 提交线程（请求线程）捕获
        if (scope == null) {
            return runnable;
        }
        return () -> {
            DataScopeContext.set(scope);
            try {
                runnable.run();
            } finally {
                DataScopeContext.clear();
            }
        };
    };
}
```

各类数据权限实现的适配方式：

| 实现方式 | 异步导出是否可用 | 说明 |
| --- | --- | --- |
| AOP 外层 + ThreadLocal（接口内部读上下文拼 SQL） | 需透传 | 后台会重新经过 Spring 代理；仅在原请求线程建立的权限上下文须通过 `TaskDecorator` 透传 |
| AOP 在 Service 层（切面链内层） | 通常可用 | 后台仍会执行，所需安全上下文也必须在任务线程可用 |
| `@DataScope` 类注解直接修改方法参数 | 取决于入参 | 提交时绑定的 DTO 值会复制，后台不会复用原参数对象 |
| MyBatis 拦截器读 ThreadLocal 拼 SQL | 需透传 | 拦截器在任务线程执行，透传 ThreadLocal 后同样生效 |

> **强烈建议**：数据权限 AOP / 拦截器把「上下文为空」处理为**快速失败**，而不是跳过权限条件，
> 避免异步场景静默越权。使用 Spring Security 时，可注册 `TaskDecorator`，用 `DelegatingSecurityContextRunnable` 包装任务以透传安全上下文。

### 异步导出的注意事项

- 异步线程通过 Spring 代理重放 Controller。已绑定的 `@RequestBody` DTO 不会重复读取；后台可读取快照中的参数、请求头、主体名称和安全标量属性，但不能读取原请求体、访问 Servlet 会话或向原响应写入；依赖这些能力的接口用同步导出。
- 任务状态保存在内存中；进度查询和下载必须路由到任务所在实例。共享文件存储不共享任务状态。
- 租户 / 登录等 ThreadLocal 上下文如需透传，注册标准 `TaskDecorator` Bean 即可（组件会自动应用）；
- 文件默认落本地临时目录，接入 OSS 只需实现 `ExportFileStorage` 并注册为 Bean；
- 全局统一响应包装器不会污染任务信息响应体：组件内置 advice 以最低优先级最后写入任务 JSON；
- 进度 / 下载接口会经过应用自身的安全过滤器，需按需在网关或权限配置中放行。

## 支持的返回类型

组件会自动从方法返回值中提取数据：

| 返回类型        | 说明                           |
|-------------|------------------------------|
| `List<VO>`  | 直接使用列表数据                     |
| `IPage<VO>` | MyBatis-Plus 分页，自动取 records  |
| `Page<VO>`  | Spring Data 分页，自动取 content   |
| 其他类型        | 自定义 `ExcelDataConverter` 转换器 |

## 自定义扩展

### 自定义响应转换器

返回类型不在内置支持范围内时，实现 `ExcelDataConverter` 并注册为 Spring Bean：

```java
@Component
public class MyResultConverter implements ExcelDataConverter<MyResult<?>> {

    @Override
    public List<?> convert(MyResult<?> source) {
        return source.getData();
    }
}
```

### 自定义分页参数处理器

使用自定义分页 DTO 时，继承 `PageParamHandler` 并注册为 Spring Bean：

```java
@Component
public class MyPageParamHandler extends PageParamHandler<MyPageRequest> {

    @Override
    public void accept(MyPageRequest page, int pageNumber, int pageSize) {
        page.setPageNum(pageNumber);
        page.setPageSize(pageSize);
    }
}
```

### 自定义数据转换器

组件内置以下 Fesod 转换器，注册为 Bean 即可生效：

- [`BooleanToChineseConverter`](src/main/java/io/github/luozhan/excel/converter/BooleanToChineseConverter.java)：将
  `Boolean` 显示为 `是/否`
- [`LongToStringConverter`](src/main/java/io/github/luozhan/excel/converter/LongToStringConverter.java)：将 `Long`
  按字符串写入，避免 15 位后精度丢失

```java
@Bean
public BooleanToChineseConverter booleanToChineseConverter() {
    return new BooleanToChineseConverter();
}

@Bean
public LongToStringConverter longToStringConverter() {
    return new LongToStringConverter();
}
```

如需对其他 Java 类型做统一格式化，可参照上述转换器实现 `org.apache.fesod.sheet.converters.Converter` 并注册到 Spring 容器。

## 试用

### 可视化 Demo（模拟数据，无需数据库）

```bash
./run-demo.sh
```

打开 http://localhost:18080/ ，页面提供两个按钮：

- **同步导出**：浏览器等待约 5 秒后直接下载 5,000 行 Excel，期间无进度反馈；
- **异步导出**：立即返回任务 ID，进度条按 `exportedRows / totalRows` 实时刷新
  （每批 200 条、每批 sleep 200ms 模拟数据库慢查询，共 25 批），完成后出现下载按钮。

也可在 IDEA 中直接运行 [`DemoApplication`](src/test/java/io/github/luozhan/excel/demo/DemoApplication.java)（test 源码目录）。

### 业务示例（H2 数据库）

启动 [`SampleApplication`](src/test/java/io/github/luozhan/excel/sample/SampleApplication.java)，访问：

```
http://localhost:8080/list/export
http://localhost:8080/page/export
```

## 实现说明

<p align="center">
  <img src="./assets/readme/workflow.svg" width="900" alt="零侵入导出链路：请求追加 /export，ExportHandlerMapping 重写路径，ExportExcelAspect 分批查询，Apache Fesod 流式写入 xlsx，游标分页模式下由 MyBatis 拦截器改写 SQL">
</p>

本组件采用自定义 `HandlerMapping` + 注解 AOP 实现：

1. `ExportHandlerMapping` 拦截以 `/export` 结尾的请求，将路径重写为原始接口路径后交给 Spring MVC 处理；
2. `ExportExcelAspect` 在方法执行前后接管响应，根据返回类型分批查询数据；
3. 游标分页模式下，通过 ThreadLocal 与 MyBatis 拦截器协作，自动改写目标 SQL，对业务代码和普通查询零影响；
4. 异步模式下，切面把输出目标从响应流切换为任务文件，并在每批写入后刷新任务进度，由 `ExportTaskManager` 负责超时与过期清理。

## 许可证

Apache License 2.0
