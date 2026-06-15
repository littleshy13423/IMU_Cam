# RTK 设备不可用时的 GPS / IMU 降级处理机制



## 1. 概述



本应用在测量天线参数时依赖两类数据源：



- **外部 RTK 设备**：通过蓝牙连接，提供高精度定位坐标和航向角数据（来自 `$HDT` / `$HEADINGA` NMEA 语句），定位精度可达厘米级

- **手机内置传感器**：通过 Android SensorManager 获取 GPS 位置、磁力计航向、加速计重力数据



当外部 RTK 设备不存在、蓝牙未连接或数据无效时，系统**不会自动切换**，而是将两种数据源**并行采集**，在分析阶段**分别计算并展示两套结果**。手机传感器数据作为"内置方向"的结果，RTK 数据作为"外部方向"的结果，两者在界面上并列显示，由用户自行判断。



---



## 2. 两套并行数据管道



系统在拍照时同时激活两套独立的数据采集管道：



### 2.1 管道 A — 手机内置传感器（SensorDataSingleton）



`SensorDataSingleton.kt` 负责采集手机所有传感器数据，以单例形式在内存中持续更新：



| 传感器类型 | Android API | 用途 |

|-----------|-------------|------|

| GPS 位置 | `LocationManager.GPS_PROVIDER` | 备用定位坐标 |

| 加速计 | `TYPE_ACCELEROMETER` | 计算手机俯仰角和稳定性 |

| 陀螺仪 | `TYPE_GYROSCOPE` | 角速度数据 |

| 磁力计 | `TYPE_MAGNETIC_FIELD` | 与加速计融合计算航向 |

| 方向传感器 | `TYPE_ORIENTATION`（已废弃） | 航向角（磁北方向） |

| 重力传感器 | `TYPE_GRAVITY` | 分离重力分量 |



**航向角融合算法**（`SensorDataSingleton.onSensorChanged()` 中）：

```

SensorManager.getRotationMatrix(rotationMatrix, null, accelValues, magnetValues)

SensorManager.getOrientation(rotationMatrix, mOrientationAngles)

→ angleList = [ azimuth, pitch, roll ]

```

即通过`加速计 + 磁力计`数据融合得到航向角（相对于磁北）。



### 2.2 管道 B — 外部 RTK 设备（DataManage）



`DataManage.java` 是 RTK 数据的单例管理器，存储从蓝牙接收并解析的所有 RTK 数据：



| 数据字段 | 来源 | 内容 |

|---------|------|------|

| `bluetoothEntity` | `$GPGGA` NMEA | 经纬度、高程、定位质量 |

| `orientationList` | `$HDT` NMEA | 航向角（RTK 磁北航向） |

| `headingStateList` | `$HEADINGA` NMEA | 定位质量状态（固定解/浮点解） |

| `ggaString` | `$GPGGA` 原始字符串 | 供 NTRIP 服务使用 |



**航向角解析**（`BluetoothClient.gphdtToJson()` 中）：

```java

// HDT 消息格式：HDT,<heading>,T

// heading 为真北航向角（度）

azimuth = Double.parseDouble(gphdtEntity.getHeading()) + 90; // 加90度为天线参考系

```



---



## 3. 降级判断逻辑



系统通过以下条件判断 RTK 数据是否可用：



```kotlin

// CameraActivity 中的实时状态显示

private fun rtkAzimuth(): String {

    if (BluetoothStateHelper.getInstance().isHasStarted                          // 蓝牙已启动

        && DataManage.getInstance().orientationList?.isNotEmpty() == true) {    // HDT 数据已收到

        return "外部方向: ${DataManage.getInstance().orientationList.last().x}"

    }

    return ""  // RTK 不可用时，返回空字符串

}

```



```kotlin

// CameraActivity 中的 GPS 位置判断

private fun getLastLocation(): Location? {

    return SensorDataSingleton.getLastLocation()  // 始终使用手机 GPS

}

```



| RTK 状态 | 判断条件 | 后果 |

|---------|---------|------|

| 蓝牙未连接 | `BluetoothStateHelper.isHasStarted = false` | RTK 分析分支完全跳过 |

| HDT 消息未收到 | `DataManage.orientationList` 为空 | RTK 航向数据为空 |

| HEADINGA = "NARROW_FLOAT" | 精度降级 | RTK 分析运行但显示"搜星质量差"警告 |

| HEADINGA = "NONE" | 无有效定向 | RTK 航向标记为"定向无效" |

| 手机磁力计不可用 | `SensorDataSingleton.orientationList` 为空 | 内置方向显示为空 |



---



## 4. 拍照时刻的数据捕获



在 `CameraActivity.onPicture()`（拍照触发）和 `createPicture()` 中，**两套数据同时写入 Picture 对象**：



```kotlin

// 两套数据同时写入照片记录

val rtkOrientationJson = if (DataManage.getInstance().orientationList != null

                             && DataManage.getInstance().orientationList.size > 0) {

    Gson().toJson(DataManage.getInstance().orientationList)  // RTK 航向

} else {

    ""

}



val orientationJson = Gson().toJson(SensorDataSingleton.orientationList)  // 手机磁力计航向

val angleJson = Gson().toJson(SensorDataSingleton.angleList)              // 手机融合航向

```



生成的 `Picture` 对象包含：



| 字段 | 数据来源 | RTK 可用时 | RTK 不可用时 |

|------|---------|-----------|-------------|

| `orientation` | 手机方向传感器 | 有数据 | 有数据 |

| `angle` | 手机融合航向（加速计+磁力计） | 有数据 | 有数据 |

| `rtkOrientation` | RTK HDT 航向 | 有数据 | **空字符串** |

| `rtkState` | RTK 定位质量状态 | 有数据 | **空字符串** |

| `latitude` / `longitude` | 手机 GPS | 有数据（RTK 优先） | 手机 GPS |



> **注意**：当 RTK 设备连接时，`Picture` 中的 GPS 坐标以 RTK 数据为准；当 RTK 不可用时，使用 `SensorDataSingleton.getLastLocation()` 即手机内置 GPS 定位。



---



## 5. 分析阶段的降级处理



### 5.1 两套分析参数生成



在 `CommonUtils.kt` 中存在两套参数生成函数：



**primary 分析**（`generateInParam`）— 使用手机传感器：

```kotlin

// 从 picture.orientation 读取手机磁力计数据

val sideOriSensorDataList = Gson().fromJson(

    picture.orientation,

    ArrayList::class.java

) as ArrayList<TimestampSensor>



// 以拍照时刻为中心，取 ±20ms 内的传感器数据

val filtered = sideOriSensorDataList.filter {

    abs(it.time_usec - picture.timestamp) < MAX_TIMESTAMP  // MAX_TIMESTAMP = 20ms

}

val sideOriSensor = averageOrientationSensorData(filtered)[0].turn()

```



**secondary 分析**（`generateRtkInParam`）— 使用 RTK 数据：

```kotlin

// 从 picture.rtkOrientation 读取 RTK 航向数据

val sideOriSensorDataList = Gson().fromJson(

    picture.rtkOrientation,  // RTK 不可用时为空字符串

    ArrayList::class.java

) as ArrayList<TimestampSensor>



// 不做时间过滤，使用所有 RTK 数据（RTK 数据更稀疏但更精确）

val sideOriSensor = averageOrientationSensorData(sideOriSensorDataList)[0].turn()

```



关键区别：

- **手机传感器路径**：以拍照时刻为基准，在 ±20ms 窗口内筛选数据，保证传感器数据与照片时间同步

- **RTK 路径**：不做时间过滤，RTK 数据本身采样率低（通常 5Hz），全部数据都参与平均以提高精度



### 5.2 分析执行与展示



在 `BaseAnalysisAntennaActivity.kt` 中，分析按以下顺序执行：



```kotlin

// PRIMARY 分析（始终执行）—— 使用手机传感器

fun analysisResult() {

    val inParam = generateInParam(antennaSide!!, picture!!, antennaModel!!)

    val analysis = Analysis.analysis(inParam)       // 始终调用

    antenna?.result = Gson().toJson(analysis)       // 作为主结果保存



    displayPrimaryResult(analysis)                   // 显示"内置方向"结果



    rtkAzimuthResult()    // 运行 secondary RTK 分析（如有数据）

    rtkState()            // 检查并显示 RTK 质量警告

}



// SECONDARY 分析（条件执行）—— 使用 RTK 数据

private fun rtkAzimuthResult() {

    if (picture!!.rtkOrientation.isNotEmpty()) {    // RTK 不可用时直接跳过

        val rtkInParam = generateRtkInParam(antennaSide!!, picture!!, antennaModel!!)

        val rtkAnalysis = rtkInParam?.let { Analysis.analysis(it) }

        displaySecondaryResult(rtkAnalysis)          // 显示"外部方向"结果

    }

}

```



### 5.3 降级场景汇总



| 场景 | Primary 分析（手机传感器） | Secondary 分析（RTK） | 界面展示 |

|------|--------------------------|---------------------|---------|

| RTK 蓝牙已连接，固定解 | 正常执行 | 正常执行，显示外部方向 | 两套结果并列 |

| RTK 蓝牙已连接，浮点解 | 正常执行 | 正常执行，显示外部方向 | 两套结果并列 + "搜星质量差"警告 |

| RTK 未连接 / 未启动 | 正常执行 | **跳过** | 仅显示内置方向结果 |

| RTK 已连接但无 HDT 数据 | 正常执行 | **跳过** | 仅显示内置方向结果 |

| 手机磁力计不可用 | **数据稀疏，精度下降** | 取决于 RTK | 内置方向可能为空 |



---



## 6. 实时状态显示的降级处理



在相机预览界面底部状态栏中，两套数据源始终并列显示，互不干扰：



```

┌─────────────────────────────────────────────┐

│ 俯仰角: 12.3°  │ 稳定度: 良  │ 磁场: 正常  │

│ 内置方向: 45.2° │ 外部方向: 45.8°          │  ← RTK 不可用时"外部方向"不显示

│ 数据状态: 固定解                                 │  ← RTK 不可用时整行不显示

└─────────────────────────────────────────────┘

```



显示逻辑：

- `内置方向`：始终显示（来自 `SensorDataSingleton.orientationList`）

- `外部方向`：仅在蓝牙已启动且收到 HDT 数据时显示

- `数据状态`：仅在蓝牙已启动且收到 HEADINGA 数据时显示，显示"固定解"、"浮点解"或"定向无效"



---



## 7. GPS 定位的降级



定位坐标的降级处理在 `createPicture()` 中完成：



```kotlin

val lat = if (DataManage.getInstance().bluetoothEntity != null) {

    DataManage.getInstance().bluetoothEntity.latitude   // RTK 定位（厘米级）

} else {

    SensorDataSingleton.getLastLocation()?.latitude     // 手机 GPS（米级）

}

```



| RTK 状态 | 定位数据来源 | 理论精度 |

|---------|------------|---------|

| RTK 设备连接，固定解 | RTK `$GPGGA` | 厘米级 |

| RTK 设备连接，浮点解 | RTK `$GPGGA` | 分米~米级 |

| RTK 未连接 | 手机 GPS_PROVIDER | 米~十米级 |



---



## 8. 总结



本应用的降级策略并非"自动切换"，而是**双轨并行 + 有条件展示**：



1. **采集阶段**：手机传感器和 RTK 设备同时采集，互不干扰，数据各自独立存储

2. **分析阶段**：Primary 分析始终使用手机传感器；Secondary 分析仅在 RTK 数据存在时才执行

3. **展示阶段**：RTK 可用时同时展示两套结果，RTK 不可用时仅展示手机传感器结果

4. **GPS 定位**：RTK 定位不可用时自动降级到手机内置 GPS



这种设计的优点是：无论 RTK 设备状态如何，分析功能始终可用，用户不会因设备问题而完全无法工作。同时两套结果并列也有利于交叉验证测量精度。