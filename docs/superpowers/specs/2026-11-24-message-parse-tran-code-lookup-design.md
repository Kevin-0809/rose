# 请求报文解析四位交易码查找优化设计

## 背景

请求报文解析任务当前在任务启动时加载 `ana_tran_catalog`，使用服务码查找四位交易码 `tran_code`，并将结果缓存到内存。部分服务码的四位交易码维护在 `ana_tran_code_service_mapping` 中，需要让该映射表优先于交易目录表。

## 目标

任务加载交易码缓存时，先按 `ana_tran_code_service_mapping."528_service_code"` 建立服务码到 `tran_code` 的映射；随后从 `ana_tran_catalog` 补充映射表未命中的服务码。报文解析阶段继续复用任务级缓存，不针对单条报文新增数据库查询。

## 数据优先级

对于同一个服务码：

1. 优先使用 `ana_tran_code_service_mapping."528_service_code"` 对应的 `tran_code`。
2. 映射表未命中时，使用 `ana_tran_catalog.service_code` 对应的 `tran_code`。
3. 两个表都未命中时，保持当前未找到交易码的行为。

映射表中同一个 `"528_service_code"` 存在多条记录时，按 `mapping_id` 升序读取并保留第一条有效记录，保证结果稳定。空服务码或空交易码不写入缓存。

## 实现范围

- 修改 `ParseTaskRunner.loadCatalog()`，先加载映射表，再加载交易目录表。
- 继续使用现有任务级 `Map<String, String>` 缓存，并通过 `putIfAbsent` 保证目录表不会覆盖映射表结果。
- 不修改其他报表、迁移或配置查询场景中的 `ana_tran_catalog` 逻辑。

## 测试

在 `ParseTaskRunnerTest` 中覆盖：

- 映射表命中时优先返回映射表的 `tran_code`，即使目录表存在不同值；
- 映射表未命中时回退到 `ana_tran_catalog`；
- 任务运行过程中复用已加载缓存，不因分桶数量增加而重复查询交易码表。
