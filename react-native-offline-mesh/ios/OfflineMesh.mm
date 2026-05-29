#import "OfflineMesh.h"
#if __has_include("react_native_offline_mesh-Swift.h")
#import "react_native_offline_mesh-Swift.h"
#elif __has_include("OfflineMesh-Swift.h")
#import "OfflineMesh-Swift.h"
#endif

@interface OfflineMeshBridge : NSObject
+ (instancetype)shared;
- (void)getOrCreateNodeId:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject;
- (void)getStatus:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject;
- (void)getPowerMode:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject;
- (void)setPowerMode:(NSString *)mode resolve:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject;
- (void)getRequiredPermissions:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject;
- (void)start:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject;
- (void)stop:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject;
- (void)sendMessage:(NSDictionary *)input resolve:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject;
- (void)sendNormalMessage:(NSString *)payload resolve:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject;
- (void)sendPriorityMessage:(NSString *)payload resolve:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject;
- (void)sendStatusMessage:(double)flags payload:(NSString *)payload resolve:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject;
- (void)getStoredMessages:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject;
- (void)clearExpired:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject;
- (void)clearAllLocalStateForDebug:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject;
@end

@implementation OfflineMesh

RCT_EXPORT_MODULE(OfflineMesh)

- (instancetype)init
{
  if ((self = [super init])) {
    [[NSNotificationCenter defaultCenter] addObserver:self
                                             selector:@selector(handleMeshNotification:)
                                                 name:@"OfflineMeshBridgeEvent"
                                               object:nil];
  }
  return self;
}

- (void)dealloc
{
  [[NSNotificationCenter defaultCenter] removeObserver:self];
}

- (NSArray<NSString *> *)supportedEvents
{
  return @[ @"OfflineMeshMessage", @"OfflineMeshStatus", @"OfflineMeshLog" ];
}

- (dispatch_queue_t)methodQueue
{
  return dispatch_get_main_queue();
}

- (void)getOrCreateNodeId:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [[OfflineMeshBridge shared] getOrCreateNodeId:resolve reject:reject];
}

- (void)getStatus:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [[OfflineMeshBridge shared] getStatus:resolve reject:reject];
}

- (void)getPowerMode:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [[OfflineMeshBridge shared] getPowerMode:resolve reject:reject];
}

- (void)setPowerMode:(NSString *)mode resolve:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [[OfflineMeshBridge shared] setPowerMode:mode resolve:resolve reject:reject];
}

- (void)getRequiredPermissions:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [[OfflineMeshBridge shared] getRequiredPermissions:resolve reject:reject];
}

- (void)start:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [[OfflineMeshBridge shared] start:resolve reject:reject];
}

- (void)stop:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [[OfflineMeshBridge shared] stop:resolve reject:reject];
}

- (void)sendMessage:(NSDictionary *)input resolve:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [[OfflineMeshBridge shared] sendMessage:input resolve:resolve reject:reject];
}

- (void)sendNormalMessage:(NSString *)payload resolve:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [[OfflineMeshBridge shared] sendNormalMessage:payload resolve:resolve reject:reject];
}

- (void)sendPriorityMessage:(NSString *)payload resolve:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [[OfflineMeshBridge shared] sendPriorityMessage:payload resolve:resolve reject:reject];
}

- (void)sendStatusMessage:(double)flags payload:(NSString * _Nullable)payload resolve:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [[OfflineMeshBridge shared] sendStatusMessage:flags payload:payload resolve:resolve reject:reject];
}

- (void)getStoredMessages:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [[OfflineMeshBridge shared] getStoredMessages:resolve reject:reject];
}

- (void)clearExpired:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [[OfflineMeshBridge shared] clearExpired:resolve reject:reject];
}

- (void)clearAllLocalStateForDebug:(RCTPromiseResolveBlock)resolve reject:(RCTPromiseRejectBlock)reject
{
  [[OfflineMeshBridge shared] clearAllLocalStateForDebug:resolve reject:reject];
}

- (void)addListener:(NSString *)eventName
{
}

- (void)removeListeners:(double)count
{
}

- (std::shared_ptr<facebook::react::TurboModule>)getTurboModule:
    (const facebook::react::ObjCTurboModule::InitParams &)params
{
    return std::make_shared<facebook::react::NativeOfflineMeshSpecJSI>(params);
}

+ (NSString *)moduleName
{
  return @"OfflineMesh";
}

- (void)handleMeshNotification:(NSNotification *)notification
{
  NSDictionary *userInfo = notification.userInfo;
  NSString *name = userInfo[@"name"];
  NSDictionary *payload = userInfo[@"payload"];
  if (name != nil && payload != nil) {
    [self sendEventWithName:name body:payload];
  }
}

@end
