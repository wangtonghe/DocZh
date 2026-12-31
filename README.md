# <img src="src/main/resources/META-INF/pluginIcon.svg" width="36" alt=""> 注译 · Javadoc 中文阅读器

[下载 0.0.4 预览版](https://github.com/wangtonghe/DocZh/releases/download/v0.0.4/DocZh-0.0.4.jar) · [版本记录](CHANGELOG.md) · [反馈问题](https://github.com/wangtonghe/DocZh/issues) · [MIT](LICENSE)

在 IntelliJ IDEA 里读 Java 源码时，直接在英文注释的位置显示中文。再次执行即可恢复原文，源文件和依赖 JAR 保持不变。适合读第三方库、JDK 源码和项目中的英文方法文档。

| 英文原文 | 原位中文示例 |
| --- | --- |
| Returns the last element, or throws an exception if the list is empty. | 返回最后一个元素。列表为空时抛出异常。 |
| `@param index` the zero-based position | `@param index` 从 0 开始的位置 |
| `@throws IOException` if the stream is closed | `@throws IOException` 流已关闭时抛出 |

## 第一次使用

1. 在 [Releases](https://github.com/wangtonghe/DocZh/releases) 下载插件 JAR。在 IDEA 的「设置 → 插件 → 齿轮 → 从磁盘安装插件」选择该文件，按提示重启。首版在 IDEA 2026.1.2 验证，要求启用 Java 插件。
2. 打开「设置 → 工具 → 注译 (DocZh)」，填入接口地址、服务商提供的模型 ID 和 API Key。点「测试连接」收到中文后应用。测试只发一句固定示例，可能产生少量费用。
3. 光标放在英文 Javadoc 或方法签名上，右键选择「翻译 JavaDoc / 恢复英文」。默认快捷键为 macOS `⌘ ⌥ ⇧ Y`，其他平台 `Ctrl Alt Shift Y`，可在 Keymap 调整。

**旧 DocZh 1.x 用户**　公开预览版从 0.0.1 重新编号。先在插件管理中卸载旧版并按提示重启，再从磁盘安装新版。沿用插件 ID `local.doczh` 和原设置键，迁移后请核对密钥和已开启的项目开关。

## 自动翻译

在「工具」或编辑器右键菜单中勾选「注译 · 自动翻译可见 JavaDoc（当前项目）」。新项目默认关闭，选择按项目与接口地址记忆。

- 当前页和新打开的 Java 文件都会生效。暂停滚动约 450 毫秒后逐条处理可见的类、接口、方法和构造器注释，包括 IDEA 渲染后的文档。依赖需要附带源码。字段注释可手动翻译。
- 暂时想看某条英文时，再次执行手动翻译。只要文件内容保持不变，该标签页不会自动重译这条注释。关掉模式将撤销自动译文，保留手动译文。
- 手动折叠的源码不会自动展开。接口失败时当前标签页暂停自动调用，修复配置后重新开启即可。

## 接口和隐私

| 配置项 | 填写方式 |
| --- | --- |
| Base URL | 例如 `https://api.openai.com/v1`，也可用服务商的完整 Chat Completions 地址。仅填域名会补上 `/v1/chat/completions`，自定义前缀会补上 `/chat/completions`。 |
| 模型 ID | 使用服务商实际提供的模型标识。模型需支持非流式请求和按提示返回 JSON 数组。 |
| API Key | 无需填写 Bearer 前缀。留空沿用该地址已保存的密钥，无鉴权服务可留空。密钥由 IDEA Password Safe 管理，是否跨重启保留取决于 IDE 设置。 |

仅本机可用 HTTP，如 `http://127.0.0.1:11434/v1`。外部服务需支持 HTTPS、Bearer 鉴权和 `choices[0].message.content`。不支持 Responses API、URL 查询参数或自定义鉴权头。

**请仅使用获准接收这些内容的模型。** 每条注释通常发一次请求，输入可能包括参数说明、标识符和内联代码。即使只露出一行，也可能发送这条注释的全部待译段落。不会上传整个 Java 文件。浏览更多方法会增加调用费用，关闭开关无法撤回已发送的请求。切换接口配置时，尚未取得完整配置的旧翻译任务将失效；旧响应不会再应用到编辑器。

支持独占行的传统 `/** … */`，每条最多 12000 字符。代码块、复杂 HTML、混合语言和未通过校验的段落可能保留英文。模型可能误译否定或时序条件，重要行为请核对原文。

## 接收更新

在「设置 → 插件 → 齿轮 → 管理插件仓库」添加以下地址，再通过 IDEA 的插件更新功能检查预览版。也可从 Releases 手动更新。

```text
https://raw.githubusercontent.com/wangtonghe/DocZh/main/updatePlugins.xml
```

此渠道由项目维护者提供，独立于 JetBrains Marketplace。安装包校验值见每个预览版的 SHA256SUMS。配置方法见 [JetBrains 自定义插件仓库说明](https://plugins.jetbrains.com/docs/intellij/custom-plugin-repository.html)。

## 开发与验证

使用 JDK 25 和 IntelliJ IDEA 2026.1.2。将 IDEA_HOME 指向包含 lib 和 plugins 的目录。macOS 默认使用 /Applications/IntelliJ IDEA.app/Contents。

```sh
export IDEA_HOME="/path/to/idea"
./gradlew clean build
```

Windows 使用 gradlew.bat。输出为 build/libs/DocZh-版本号.jar。Gradle 只引用本地 IDE 的编译库。regression 任务通过回环 HTTP 服务验证请求、鉴权、段落还原和失败回退。verifyRelease 检查安装包、版本记录和更新源。测试无需真实 API Key。

提交问题时请附 IDEA 版本、插件版本、可公开的最小注释示例和具体操作步骤。请勿附带密钥、内部地址或敏感源码。
