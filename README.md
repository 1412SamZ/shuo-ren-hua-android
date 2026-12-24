# 说人话 · Android MVP

这是一个完全本地处理的 Android MVP：按一下开始说，松开后用安装包内的 SenseVoice（sherpa-onnx）识别普通话，再用纯 Java 的规则和抽取式清理整理成可直接发送的文字。没有 `INTERNET` 权限，也没有生成式大模型或云端回退。

## 构建

在有 Android SDK、JDK 17+ 和 Gradle 的环境中运行：

```bash
./gradlew test assembleDebug
```

APK 输出在 `app/build/outputs/apk/debug/app-debug.apk`。

仓库不把 229 MB 的 ONNX 权重提交到普通 Git 历史（GitHub 单文件限制为 100 MB）。GitHub Release `v0.1.0` 会提供 `sensevoice-model.int8.onnx` 和可直接安装的 APK。下载模型后放到 `app/src/main/assets/model/model.int8.onnx`，再执行构建：

```bash
gh release download v0.1.0 --repo 1412SamZ/shuo-ren-hua-android \
  --pattern sensevoice-model.int8.onnx --dir app/src/main/assets/model
./gradlew assembleDebug
```

## 行为边界

- 单人普通话短录音，最长 60 秒；录音切到后台会取消。
- 本地识别失败或没有听清时只提示重说，不生成猜测内容。
- 文本整理只删除明确口头禅、精确重复和明确改口，保留否定、条件、疑问、不确定语气、数字和人名。TF-IDF 仅保留为后续候选排序接口，当前不自动删除相似但可能包含新事实的句子。
- 结果可复制，也可以展开查看原话；录音不保存，识别结果仅留在当前页面。

## 模型与许可证

安装包和 Release 模型包含 `model/model.int8.onnx`、`model/tokens.txt` 和 `model/MODEL_LICENSE`。模型使用 SenseVoice / FunASR 模型开源协议，发布时必须保留模型名称和出处，并遵守 `MODEL_LICENSE`；sherpa-onnx AAR 的许可证和源码请以其上游发布包为准。

## 仍需真机验收

源码、APK 构建和纯 Java 文本测试可以在本地验证；真实麦克风、不同 Android 设备上的识别质量、耗时和内存仍需要在有 USB 调试权限的设备上测量。
