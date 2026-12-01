# SPEC-Driven Development 约束文档
- 参考 Notion Page ID: 37d0ec7a4b9280bd8c84c922f57f6d3e

# 全局研发环境与行为准则
- 参考 Notion Page ID: 37d0ec7a4b928005aee8d863af5b2518

# 开源车联网研发与行为准则
- 参考 Notion Page ID: 37d0ec7a4b92802d8915c7c310e24486

# 当前项目需求文档
- 参考 Notion Page ID: 4080ec7a4b9280958756c686e0d84963
- 变更记录 Notion Page ID: 305a57cdc9454b84bce8c0886d35180d

# 当前项目设计文档
- 参考 Notion Page ID: 4080ec7a4b92800d9d50d90d49a50427
- 变更记录 Notion Page ID: c8f3b07a76bf40ff9a852173ff70f9e5

# 当前项目系统架构文档
- 参考 Notion Page ID: 4120ec7a4b928056b428ce105d2a574e

# 当前项目功能架构文档
- 参考 Notion Page ID: 4130ec7a4b92803c85e6cba0775b6746

# 当前项目数据库文档
- 参考 Notion Page ID: 4130ec7a4b92804c8b04eb02b855901b

# 当前项目错误码文档
- 参考 Notion Page ID: 4290ec7a4b9280398524fd12b08d6dfc

# graphify

This project has a graphify knowledge graph at graphify-out/.

Rules:
- Before answering architecture or codebase questions, read graphify-out/GRAPH_REPORT.md for god nodes and community structure
- If graphify-out/wiki/index.md exists, navigate it instead of reading raw files
- For cross-module "how does X relate to Y" questions, prefer `graphify query "<question>"`, `graphify path "<A>" "<B>"`, or `graphify explain "<concept>"` over grep — these traverse the graph's EXTRACTED + INFERRED edges instead of scanning files
- After modifying code files in this session, run `graphify update .` to keep the graph current (AST-only, no API cost)
