# 生产 Host 实测（2026-12-11，真实凭据 + 真实 Relay）

probe 以虚拟手表扬声设备与本机 Host 完成配对，走生产 `dsh.r2049.cn` 的真实 Relay/Noise/RPC。

| 调用 | 参数 | 结果 |
| --- | --- | --- |
| `session/list` | `{"_request":{}}` | `{ok:true,value:{items:[…]}}`，**45 条**；每条含 `sessionId`（形如 `session-<uuid>`）、`title`（顶层，可能为 `null`）、`blank`、`running`、`agentAvailable`、`updatedAt`、`cwd`、`projections.values.{title,tokenUsage,permissions,modelSelection,subagentCatalog}` |
| `workspace/pinSession` | `{"request":{"sessionId":…}}` | `{ok:true,value:{pinnedSessionIds:[…]}}` ✅ 生效 |
| `workspace/unpinSession` | 同上 | 返回缩减后的 `pinnedSessionIds` ✅ |
| `commands/execute` | `{"agentId":"<sessionId>","line":"/help","images":[]}` | `{ok:true}` ✅ |
| `commands/list` | `{"agentId":"<sessionId>"}` | `{ok:true,value:[{name,description,input?}]}` ✅ |
| `session/modelCatalog` | `{}` | `{default,routableProviders,groups[{id,name,models[{id,name,reasoning}]}]}` ✅ |
| `workspace/list` | — | **不在允许清单**（`endpoint is not allowed`），置顶状态只能来自 pin/unpin 的返回值 |

**结论（对应四条反馈）**
1. `commands/execute` 正确形状是 `{agentId, line, images}`（`agentId` 就是 `sessionId`），此前发 `{request:{…}}` 必然被边界拒绝 → 「命令无法执行」。
2. 置顶 RPC 本来有效，但 `session/list` 不返回置顶状态、`workspace/list` 不可用 → 客户端必须自己保存 pin/unpin 返回的 `pinnedSessionIds` 并据此排序，否则界面永远不变 → 「置顶无效」。
3. `session/list` 里 `blank:true` 且 `agentAvailable:false` 的会话标题就是 `null`/空 → 这些是**空会话**，是「大量垃圾 null 标题」的来源；需按 `blank` 过滤。
4. 「字偏上」与数据无关，需在真机/模拟器上做像素测量后修版式。
