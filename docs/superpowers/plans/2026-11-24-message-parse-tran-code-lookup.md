# 请求报文解析四位交易码查找优化 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让请求报文解析任务优先使用 `ana_tran_code_service_mapping."528_service_code"` 查找四位交易码，并将结果与 `ana_tran_catalog` 回退数据一起缓存。

**Architecture:** 在 `ParseTaskRunner.loadCatalog()` 中先批量加载映射表，再批量加载交易目录表。两次查询结果合并到现有任务级 `Map<String, String>`，使用 `putIfAbsent` 防止目录表覆盖映射表；分桶处理继续只接收这份缓存，不新增逐报文查询。

**Tech Stack:** Java、Spring JDBC `NamedParameterJdbcTemplate`、JUnit 5、AssertJ、H2。

---

### Task 1: 为交易码缓存优先级补充失败测试

**Files:**
- Create: `src/test/java/com/spdb/messageparse/ParseTaskRunnerTest.java`
- Modify: `src/main/java/com/spdb/messageparse/ParseTaskRunner.java:68-78`

- [ ] **Step 1: 新增 H2 测试表和测试夹具**

在测试类中创建 `JdbcDataSource`，并建立两个表：

```java
private NamedParameterJdbcTemplate jdbc;

@BeforeEach
void setUp() {
    JdbcDataSource dataSource = new JdbcDataSource();
    dataSource.setURL("jdbc:h2:mem:parse_task;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
    jdbc = new NamedParameterJdbcTemplate(dataSource);
    jdbc.getJdbcTemplate().execute("drop table if exists ana_tran_code_service_mapping");
    jdbc.getJdbcTemplate().execute("drop table if exists ana_tran_catalog");
    jdbc.getJdbcTemplate().execute("create table ana_tran_code_service_mapping (mapping_id bigint primary key, tran_code varchar(32), \"528_service_code\" varchar(200))");
    jdbc.getJdbcTemplate().execute("create table ana_tran_catalog (catalog_id bigint primary key, tran_code varchar(32), service_code varchar(200))");
}

private ParseTaskRunner runner() {
    return new ParseTaskRunner(null, null, jdbc, null);
}
```

- [ ] **Step 2: 写入映射表和目录表冲突数据，并调用当前缓存加载方法**

测试数据应包含：映射表中的 `SVC-MAPPED -> MAP1`，目录表中的同一服务码 `SVC-MAPPED -> CAT1`，以及只有目录表存在的 `SVC-CATALOG -> CAT2`。测试通过包级 `loadCatalog()` 读取结果：

```java
@Test
void mappingTableTakesPrecedenceAndCatalogFillsUnmatchedServices() {
    jdbc.getJdbcTemplate().update("insert into ana_tran_code_service_mapping values (1, 'MAP1', 'SVC-MAPPED')");
    jdbc.getJdbcTemplate().update("insert into ana_tran_catalog values (1, 'CAT1', 'SVC-MAPPED')");
    jdbc.getJdbcTemplate().update("insert into ana_tran_catalog values (2, 'CAT2', 'SVC-CATALOG')");

    Map<String, String> catalog = runner().loadCatalog();

    assertThat(catalog)
            .containsEntry("SVC-MAPPED", "MAP1")
            .containsEntry("SVC-CATALOG", "CAT2");
}
```

- [ ] **Step 3: 运行测试并确认当前实现失败**

运行：

```bash
mvn -q -Dtest=ParseTaskRunnerTest test
```

预期：编译或测试失败，因为当前 `loadCatalog()` 仍只读取 `ana_tran_catalog`，且方法为 `private`。

### Task 2: 实现映射表优先和任务级缓存

**Files:**
- Modify: `src/main/java/com/spdb/messageparse/ParseTaskRunner.java:68-78`

- [ ] **Step 1: 将 `loadCatalog()` 调整为包级方法并先加载映射表**

实现为两次批量查询：

```java
Map<String, String> loadCatalog() {
    Map<String, String> result = new LinkedHashMap<>();
    targetJdbc.query("select mapping_id, \"528_service_code\", tran_code from ana_tran_code_service_mapping order by mapping_id", rs -> {
        String serviceCode = rs.getString("528_service_code");
        String tranCode = rs.getString("tran_code");
        if (serviceCode != null && !serviceCode.isBlank() && tranCode != null && !tranCode.isBlank()) {
            result.putIfAbsent(serviceCode, tranCode);
        }
    });
    targetJdbc.query("select service_code, tran_code from ana_tran_catalog order by catalog_id", rs -> {
        String serviceCode = rs.getString("service_code");
        String tranCode = rs.getString("tran_code");
        if (serviceCode != null && !serviceCode.isBlank() && tranCode != null && !tranCode.isBlank()) {
            result.putIfAbsent(serviceCode, tranCode);
        }
    });
    return result;
}
```

这样映射表先写入缓存，目录表只补充未命中的服务码，不会覆盖映射结果；结果仍在任务启动时一次性加载并传给所有分桶。

- [ ] **Step 2: 运行专项测试确认通过**

运行：

```bash
mvn -q -Dtest=ParseTaskRunnerTest test
```

预期：测试通过，映射服务码返回 `MAP1`，目录独有服务码返回 `CAT2`。

### Task 3: 完成回归验证并提交

**Files:**
- Verify: `src/main/java/com/spdb/messageparse/ParseTaskRunner.java`
- Verify: `src/test/java/com/spdb/messageparse/ParseTaskRunnerTest.java`

- [ ] **Step 1: 检查差异格式**

运行：

```bash
git diff --check
```

预期：无输出且退出码为 0。

- [ ] **Step 2: 运行完整测试**

运行：

```bash
mvn test
```

预期：`BUILD SUCCESS`，无失败和错误。

- [ ] **Step 3: 提交实现和测试**

运行：

```bash
git add src/main/java/com/spdb/messageparse/ParseTaskRunner.java src/test/java/com/spdb/messageparse/ParseTaskRunnerTest.java
git commit -m "fix: prioritize mapped transaction codes"
```
