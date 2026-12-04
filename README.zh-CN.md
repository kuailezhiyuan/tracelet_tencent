# tracelet_tencent

Tracelet 的独立 Android 腾讯定位适配插件。App 添加依赖后，插件通过原生启动组件调用现有的 `TraceletServices.setProvider()`，无需向 Tracelet 添加腾讯专用代码。

首版只支持 **Android**。Tracelet iOS 目前直接创建 `CLLocationManager`，没有相同的公开注入接口；iOS、Web 和桌面调用本插件会抛出 `UnsupportedError`。

## 接入

使用[示例](example/pubspec.yaml)锁定的 MemoLanes Tracelet fork 版本。它的 Android AAR 提供 `StationaryLocationIntervalProvider`，适配器用它在静止持续录制时请求 10 秒定位间隔。AAR 由宿主的 `tracelet_android` 提供。

在腾讯位置服务控制台申请 Android 定位 Key，并配置应用与签名限制。同意流程由 App 完成，本插件在 SDK 初始化时固定设置同意标记为 true：

```dart
await TraceletTencent.configure(
  androidApiKey: token,
);
await tl.Tracelet.ready(config);
// 定位权限沿用 App 原有申请流程。
await tl.Tracelet.start();
```

`configure()` 通过独立 MethodChannel 将 Key 保存在 Android 私有 preferences 中，不会提前创建腾讯 SDK。首次定位时才执行：读取 Key → 设置 SDK 同意标记为 true → 设置 Key → 获取腾讯 Manager → 选择 WGS84 → 请求定位。

初始化已尝试后不支持在同一进程修改 Key；需要先停止 Tracelet，重启进程，再于定位前配置新 Key。配置成功只表示本地保存成功，不代表已通过腾讯服务端鉴权。

```dart
final status = await TraceletTencent.getStatus();
await tl.Tracelet.stop();
```

`getStatus()` 返回注册、配置、初始化状态及活动请求数量，不返回 Key。停止录制沿用 Tracelet.stop()。

## 调用关系

```text
Android 创建 App 进程
  → TencentStartupProvider（initOrder=200）
  → 保存原 GMS/AOSP provider
  → setProvider(TencentServicesProvider)
  → Tracelet 创建 LocationEngine 并获取客户端
  → TencentLocationClient
  → 腾讯原生 SDK
  → 转换为 Android Location
  → Tracelet 原有运动判断、过滤、持久化和事件链路
```

Tracelet 当前自带启动 provider 的顺序为 100，本插件先注册。注册时不初始化腾讯 SDK。后台冷启动同样会运行该组件，原生层自行读取已保存的 Key，不依赖 Flutter Engine。销毁 Flutter Engine 不会停止原生后台录制。

只有定位数据源被替换；运动识别、原生围栏和事件解析委托给原 provider。Tracelet 继续管理前台服务和通知，本插件不再启动另一套前台服务。

Tracelet 会缓存已取得的客户端，后调用 `setProvider()` 不会替换这些已有对象。因此，App 的其他启动组件不能早于本插件使用 Tracelet，也不能随后覆盖 provider。

Tracelet 的 Flutter 包和 Android AAR 须来自同一发布版。使用 Kotlin Gradle Plugin 2.4.21 并设置 `android.builtInKotlin=false`，也可使用支持 Kotlin 2.4 元数据的内置编译器。

## 行为与限制

- 连续录制和多个 watcher 共用一条腾讯连续订阅，以最高精度、最快所需频率获取位置，向所有活动订阅转发 SDK 返回的位置；不再模拟 `minUpdateIntervalMillis`、`minUpdateDistanceMeters`，不自行按时间、距离或重复点过滤。过滤由 Tracelet 负责。更新同一订阅的配置会保留已排队的位置。停止某个订阅不会停止其他订阅。
- 单次请求使用独立 listener，支持取消和迟到回调抑制；不增加超时定时器或覆盖 SDK 首次定位超时，由 SDK 结果／错误或调用方取消结束请求。腾讯 7.6.1.9 自身首次定位超时默认为 15 秒，移除插件定时器不代表关闭 SDK 超时。Tracelet 单次请求只提供精度，适配层不再人为设置采样周期，不会移除连续录制 listener。
- 强制 WGS84，拒绝其他坐标系结果；位置质量由 Tracelet 判断。
- 腾讯的单调时间单位为毫秒；适配层仅转换为 Android 纳秒，原样保留 SDK 时间戳，不协调两个时钟或合成缺失时间。新旧判断交给 Tracelet。
- 保留 GNSS 速度，包括实测零速度；网络结果的默认零速度不冒充实测速度。保留 SDK 提供的模拟定位标记和来源元数据。
- 高精度档使用腾讯仅 GPS 模式，平衡与低功耗档使用 GPS 和网络融合，不优先等待 GPS。连续与单次定位共用映射。请求周期直接映射到腾讯 SDK，适配层不另设下限，同模式下直接更新周期，切换模式时重新注册请求。
- **不支持 passive 请求**，请勿选择 Tracelet 的 veryLow/passive 精度。SDK 不支持批量延迟交付；配置批量延迟时会记录警告并即时交付结果。
- 注册异常向上抛出；异步 SDK 错误包含上下文与堆栈日志。既有单次接口没有错误回调，异步失败记录日志并以 null 完成。
- 腾讯 Manager 和坐标设置在进程内共享，避免其他腾讯定位组件同时修改坐标系或采样策略。

最低 Android API 26、Java 17、compile SDK 36。独立验证构建采用 AGP 9.5.1、Kotlin 2.4.21，腾讯 SDK 固定为 7.6.1.9。

## 验证

在 Prop 的 Android 构建中验证适配器，真机使用 App 自己的 Key。需要单独跑原生测试时，传入同一份 Tracelet AAR 的 `-PtraceletSdkJar=/absolute/path/to/classes.jar`，并设置 `-PflutterSdk=/absolute/path/to/flutter`。

适配代码采用 Apache-2.0；腾讯二进制 SDK 遵循腾讯自身条款。参考了 [腾讯 Flutter 插件的公开 API 用法](https://github.com/kuailezhiyuan/tencent_location_flutter_plugin)。
