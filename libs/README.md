# libs/

这个目录放**编译期**用的 Refined Storage API jar。它**不在仓库里**，需要自己下载。

`build.gradle` 按下面这个文件名查找，名字必须完全一致：

```
libs/refinedstorage-neoforge-2.0.9.jar
```

## 怎么获取

1. 打开 Refined Storage 的 CurseForge 页面：<https://www.curseforge.com/minecraft/mc-mods/refined-storage>
2. 进入 Files，选 **Minecraft 1.21.1 / NeoForge** 的 **2.0.9** 版本（与 README 里验证过的版本一致）。
3. 下载后重命名为 `refinedstorage-neoforge-2.0.9.jar`，放进本目录。

要换成别的 RS 版本，同时修改 `build.gradle` 里的 `rsApiJar` 路径、`dev-test.sh` / `dev-test.bat` 里的文件名。

## 用途

- 编译：`compileOnly`，只提供 API 签名，**不会打进成品 jar**，也不会覆盖 RS 自带的 jar。
- 自检：`dev-test.sh` / `dev-test.bat` 会把它复制到 `run-server/mods/rs.jar`，让服务端带着 RS 跑自检。
- 客户端调试：需要自己把 RS 放进 `run/mods/`，见 [BUILD.md](../BUILD.md)。

缺少这个文件时，`./gradlew build` 会在编译前直接报出一条明确的提示，而不是一大堆 `package does not exist`。
