package com.offlinemesh.reactnative

import com.facebook.react.BaseReactPackage
import com.facebook.react.bridge.NativeModule
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.module.model.ReactModuleInfo
import com.facebook.react.module.model.ReactModuleInfoProvider

class OfflineMeshPackage : BaseReactPackage() {
  override fun getModule(name: String, reactContext: ReactApplicationContext): NativeModule? =
    if (name == OfflineMeshModule.NAME) OfflineMeshModule(reactContext) else null

  override fun getReactModuleInfoProvider(): ReactModuleInfoProvider =
    ReactModuleInfoProvider {
      mapOf(
        OfflineMeshModule.NAME to ReactModuleInfo(
          OfflineMeshModule.NAME,
          OfflineMeshModule.NAME,
          false,
          false,
          false,
          true
        )
      )
    }
}
