# 怎么把它推上 GitHub

> 我（AI）在这台机器上**没有**你的 GitHub 凭据，也**不会**问你要 token。  
> 更麻烦的是：这台机器到 `github.com:443` 的 git 连接是超时的（node 能连 TCP，git 连不上），所以最后一步必须由你在**能上 GitHub 的环境**里执行。  
> 仓库已经初始化好、提交好，直接推即可。

## 方式 A：命令行（最快）

```bash
cd wxai-android

# 1. 在 GitHub 网页上先建一个空仓库：wxai-android，Public，不要勾 README/.gitignore/LICENSE
# 2. 把 <你的账号> 换掉
git remote add origin https://github.com/<你的账号>/wxai-android.git
git branch -M main
git push -u origin main
```

第一次 push 会弹出 GitHub 登录（浏览器或 token），用你自己的账号即可。

## 方式 B：SSH

```bash
git remote add origin git@github.com:<你的账号>/wxai-android.git
git branch -M main
git push -u origin main
```

## 方式 C：GitHub Desktop / VS Code

把 `wxai-android` 文件夹拖进 GitHub Desktop → Publish repository → 取消勾选 Private。

---

## 如果这台机器连不上 GitHub（当前就是这样）

我已经在 `wxai-android/dist/wxai-android.bundle` 打了一个 **git bundle**（整个仓库打成一个文件，含历史）。把这个文件夹（或 bundle）拷到能上网的电脑上：

```bash
git clone wxai-android.bundle wxai-android
cd wxai-android
git remote set-url origin https://github.com/<你的账号>/wxai-android.git
git push -u origin main
```

## 仓库里都有什么

```
wxai-android/
├─ README.md              项目介绍、原理、编译、使用
├─ CONTRIBUTING.md        参与开发：底线、代码地图、调试广播、血泪坑
├─ LICENSE                GPL-3.0
├─ docs/
│  ├─ ARCHITECTURE.md     为什么不用无障碍、ADB 怎么接、OCR 气泡判定、判重、人格/记忆/关系、废弃路径
│  ├─ USAGE.md            用户使用说明（配对、接口、人设、FAQ）
│  └─ img/                截图
├─ dist/
│  └─ wxai-7.9.apk        当前版本安装包（versionCode 73）
├─ gradlew / gradlew.bat / gradle/wrapper/   Gradle 8.7 wrapper
├─ settings.gradle.kts / build.gradle.kts / gradle.properties
└─ app/                   全部源码（Kotlin + XML）
```

## 推之前请确认

- [ ] 仓库是 **Public**（在 Settings → General → Danger Zone → Change visibility）
- [ ] `dist/wxai-7.9.apk` 的 SHA-256 是 `BBAE93AF23B7DB77A122B5C4A4B81D8B7E3B17DE8A5F097604B37B7F0731EAF0`
- [ ] 没有 `local.properties`（里面是本机 SDK 路径，已在 .gitignore）
- [ ] 没有 `adbkey.pk8` / `adbcert.der` / 任何 keystore（已在 .gitignore）
- [ ] README 里的仓库地址 / 你的用户名如需修改，改完再提交一次

## 关于许可证（重要）

`app` 依赖 `com.github.MuntashirAkon:libadb-android`，它是 **GPL-3.0**。因此：

- 仓库用 GPL-3.0 发布（`LICENSE` 已放好）
- 别人可以看、可以改、可以再分发，但**分发修改版时也要开源**
- 想闭源商用，必须先把 ADB 那层换成自己实现的（无线调试的 SPAKE2 + TLS-PSK），否则会被传染

如果你不想被 GPL 约束，也有一条路：把 `Shell.kt` 里 libadb 的那部分抽成一个可替换的接口，主仓库只放接口 + 一个「参考实现」放在单独仓库 —— 但那是后面的事，现在先按 GPL 发布最省事。