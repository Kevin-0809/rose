# SOP to SOP2CBSP Migration Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为交易码迁移映射增加交易码级别的 `sop -> sop2cbsp` 配置，仅改变交易码迁移的目标报文类型。

**Architecture:** 在 `ana_tran_code_service_mapping` 增加默认关闭的布尔字段，并将其加载到 `MigrationShardRunner.ServiceCodeMapping`。迁移时源端始终按 `sop` 查询，目标端根据该字段写入 `sop` 或 `sop2cbsp`；回放检查和清理代码不读取该字段。保留当前复合唯一约束，兼容现有数据。

**Tech Stack:** Java 17, Spring JDBC, PostgreSQL DDL, H2 tests, Maven Surefire.

---

### Task 1: 先写迁移行为失败测试

**Files:**
- Modify: `src/test/java/com/spdb/migration/MigrationShardRunnerTest.java`

- [ ] **Step 1: 扩展测试表结构和插入辅助方法**

在测试表 `ana_tran_code_service_mapping` 增加 `sop_to_sop2cbsp boolean not null default false`，并让 `insertServiceMapping` 支持传入转换标记，同时保留现有三参数调用的默认行为。

- [ ] **Step 2: 增加转换开启测试**

增加测试数据：交易码 `T-SOP-CONVERT` 映射 `PAY.SRC` 到 `CCBS.DST`，标记为 `true`；源库插入 `PAYSRC&sop` 请求；执行 `runTranCode` 后断言目标库存在 `CCBSDST&sop2cbsp`，且不存在 `CCBSDST&sop`。

- [ ] **Step 3: 增加转换关闭及其他报文类型测试**

验证默认/显式 `false` 时 `sop` 目标仍为 `sop`，并验证同一映射下 `bzjson` 和 `soap` 目标后缀不变。

- [ ] **Step 4: 运行指定测试确认当前实现失败**

运行：

```bash
mvn -Dtest=MigrationShardRunnerTest test
```

预期：新增的 `sop2cbsp` 断言失败，说明测试确实覆盖了尚未实现的行为。

### Task 2: 增加数据库字段和迁移脚本

**Files:**
- Modify: `db/ddl.sql`
- Modify: `db/20260912.sql` 或新增按日期命名的增量 SQL 文件
- Modify: `src/test/java/com/spdb/db/DatabaseScriptLayoutTest.java`

- [ ] **Step 1: 更新主 DDL**

在 `ana_tran_code_service_mapping` 中增加：

```sql
sop_to_sop2cbsp boolean not null default false,
```

并增加字段注释：`是否将源sop报文迁移为sop2cbsp`。保留现有唯一约束及交易码索引。

- [ ] **Step 2: 增加幂等升级 SQL**

增加：

```sql
alter table ana_tran_code_service_mapping
    add column if not exists sop_to_sop2cbsp boolean not null default false;
```

同时补充列注释；不得修改或删除现有映射数据。

- [ ] **Step 3: 更新 DDL 结构测试**

断言主 DDL 包含字段、`not null default false` 和字段注释，且原有复合唯一约束仍存在。

- [ ] **Step 4: 运行结构测试**

运行：

```bash
mvn -Dtest=DatabaseScriptLayoutTest test
```

预期：PASS。

### Task 3: 把转换标记接入交易码迁移

**Files:**
- Modify: `src/main/java/com/spdb/migration/MigrationShardRunner.java`

- [ ] **Step 1: 扩展 `ServiceCodeMapping`**

将 record 扩展为三个字段：`lookupServiceCode`、`targetServiceCode`、`sopToSop2cbsp`。

- [ ] **Step 2: 加载数据库字段**

在映射查询中读取 `sop_to_sop2cbsp`。从 `tp_online_service_in` 回退创建映射时传入 `false`。

- [ ] **Step 3: 保留转换标记的去重逻辑**

`distinctServiceMappings` 标准化服务码时保留布尔标记，并将去重 key 扩展为 `lookup + target + flag`，避免不同转换策略被错误合并。

- [ ] **Step 4: 修改报文类型映射**

让 `txnCodeMappings` 对 `sop` 使用：

```java
String targetMessageType = "sop".equals(messageType) && mapping.sopToSop2cbsp()
        ? "sop2cbsp"
        : messageType;
```

源 key 仍使用 `lookupServiceCode + "&" + messageType`，目标 value 使用 `targetServiceCode + "&" + targetMessageType`。报文类型列表仍保持现有三类，不把 `sop2cbsp` 作为独立扫描类型。

- [ ] **Step 5: 运行迁移测试**

运行：

```bash
mvn -Dtest=MigrationShardRunnerTest test
```

预期：PASS。

### Task 4: 完整验证并检查非目标逻辑

**Files:**
- Review only: `src/main/java/com/spdb/replay/ReplayVolumeCheckService.java`
- Review only: `src/main/java/com/spdb/migration/MigrationBatchRunner.java`

- [ ] **Step 1: 确认回放逻辑未读取新字段**

保持 `ReplayVolumeCheckService` 仅读取 `tran_code` 和 `"528_service_code"`，不改变回放检查、清理和服务码归属行为。

- [ ] **Step 2: 运行相关完整测试**

运行：

```bash
mvn -Dtest=MigrationShardRunnerTest,DatabaseScriptLayoutTest,ReplayVolumeCheckServiceTest test
```

预期：PASS。

- [ ] **Step 3: 运行完整测试套件**

运行：

```bash
mvn test
```

预期：PASS；若出现与本改动无关的环境或既有失败，记录具体测试名和错误信息，不修改无关逻辑。

- [ ] **Step 4: 检查变更范围**

运行：

```bash
git diff --check
git status --short
```

确认只包含数据库字段、交易码迁移、测试和本实施计划相关变更。
