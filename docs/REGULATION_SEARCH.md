# 消防法规检索

MCP 工具 `regulation_search(query, limit=3, as_of=null)` 从仓库内核验过的条款摘要检索。台账助手用于回答具体法规问题，合规报告可引用返回的法规依据。工具只返回证据，不执行巡检、改动台账或判定现场合规。

## 使用方式

- 「干粉灭火器多久需要报废？请给出处。」可召回 GB 55036-2022 第 10.0.8 条的摘要与适用范围。
- 「建筑消防设施每年要做几次全面检测？」查询建筑消防设施的全面检测职责。
- 「应急管理部令第 23 号从哪天起施行？按 2027-01-01 查询第十六条。」可核对新版适用日期及条款。
- 输入只有条款编号时可补充文件名。文本匹配不到特定主题或条款时，工具返回 `no_match`，前端回答说明资料不足。

默认使用中国大陆当天日期。用户明确给出查询日期时，`as_of` 使用 YYYY-MM-DD。响应带有 `as_of`、`verified_on`、`corpus_version`、`status` 和 `matches`。每条命中包含 `document`、`document_code`、`version`、`section`、`effective_on`、`expires_on`（到此日停止适用）、`scope`、`summary` 和 `source_url`。语料文件损坏或不存在时返回 `unavailable`。

## 内置语料

快照 `cn-fire-2026-11-21` 核对于 2026-11-21，仅收录中国大陆全国性规定中的选定条款。项目保存人工改写的条款摘要、适用时段和出处链接。阅读全部条文请打开发布机关或政府公开页面。

| 文件 | 收录条款和范围 |
| --- | --- |
| 《消防设施通用规范》GB 55036-2022 | 灭火器设置点、配置数量、维护、更换及报废。 [住建部公告](https://www.mohurd.gov.cn/gongkai/zc/wjk/art/2024/art_17339_767704.html) · [浙江省政府平台公开标准文本](https://zjjcmspublic.oss-cn-hangzhou-zwynet-d01-a.internet.cloud.zj.gov.cn/jcms_files/jcms1/web3539/site/attach/0/51f477d4d94f4b8387609698ea6b6672.pdf) |
| 《中华人民共和国消防法》2021 年修正 | 第十六条第二、三项与第十七条第三项，分别对应单位设施器材维护职责、建筑消防设施检测及消防安全重点单位的巡查职责。 [全国人大常委会公报](https://wb.flk.npc.gov.cn/flfg/PDF/8434808135f8473a81b079c022b9fe76.pdf) · [政府公开文本](https://www.beijing.gov.cn/zhengce/zhengcefagui/qtwj/202307/t20230726_3207767.html) |
| 《社会消防技术服务管理规定》 | 第 7 号令与第 23 号令的部分项目档案条款，工具按 2027-01-01 切换适用版本。 [第 7 号令文本](https://www.mem.gov.cn/gk/zfxxgkpt/fdzdgknr/gz11/202109/t20210913_405576.shtml) · [第 23 号令文本及施行日期](https://www.mem.gov.cn/gk/zfxxgkpt/fdzdgknr/202609/t20260921_717182.shtml) |

维护语料时编辑 [regulation_corpus.json](../src/services/regulation_corpus.json)，核对发布机关、文件编号、条款、版本生效和失效日期及适用范围。更新核验日期与语料版本，重建或重启 MCP 服务后加载新快照。用户输入只用于在该文件上做确定性匹配，无法添加文件或指定来源地址。地方政策、未收录条款和快照之后的新变化仍需查询相应官方来源。
