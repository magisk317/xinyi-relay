// SPDX-License-Identifier: GPL-3.0-or-later
// Xinyi iOS Notify: SpringBoard tweak that captures SMS and app notifications
// and hands them to the Xinyi Relay iOS companion app: SMS over the
// xinyi-relay:// deep link, app notifications over a spool file inside the
// companion's own container plus a SUSPENDED (background) launch.
//
// Design: the tweak only observes and hands off. No HTTP, no tokens, no
// credentials here - the companion app owns parsing, dedup and the
// authenticated upload; the spool keeps even that inside the app's sandbox.
//
// CALIBRATION (2026-12-19 ObjC metadata dump of SpringBoard.framework on the
// iOS 27.2 simulator runtime, then re-verified 2026-12-20 by on-device ivar
// inventory on the iDroid guest - the simulator's dyld cache is NOT
// authoritative for key names, device introspection is):
//   - SBBulletinListController / addRecord: are GONE (iOS 27). They remain
//     only as a legacy %group for pre-17 jailbreak targets.
//   - The per-notification funnel is now
//       -[SBNotificationBannerDestination postNotificationRequest:]
//     taking an NCNotificationRequest (bundleIdentifier / content.title /
//     content.body / date), the same property shape the NC stack has used
//     since iOS 13.
//   - SBBulletinLocalObserverGateway survives but only carries legacy
//     bulletin feeds (observer:addBulletin:forFeed:...), not app
//     notifications - not usable as a capture point.
//   - SBBannerCenter (the iOS 14-16 funnel) is also gone.
// Every property read below is KVC inside @try, so a renamed key degrades to
// "no capture" instead of a SpringBoard crash.

#import <Foundation/Foundation.h>
#import <objc/message.h>
#import <objc/runtime.h>
#import <fcntl.h>
#import <unistd.h>

// Diagnostics: no guest shell, so the tweak appends to a file under Media,
// which the Android host mirrors at files/root/var/mobile/Media/. Field
// forensics for load/capture/launch decisions; kept on purpose - on iDroid
// devices it is the only tweak-side evidence surface. This runs inside
// SpringBoard: keep new logging sparse and bounded (the daemon log rotates
// at 256 KB; this file historically does not).
static NSString *const kDebugLog = @"/private/var/mobile/Media/xinyi-notify-debug.log";
static void DebugLog(NSString *line) {
  @try {
    NSString *entry = [NSString stringWithFormat:@"%@ %s\n",
                       [NSDate date], line.UTF8String];
    NSFileHandle *handle = [NSFileHandle fileHandleForWritingAtPath:kDebugLog];
    if (!handle) {
      [@"" writeToFile:kDebugLog atomically:NO encoding:NSUTF8StringEncoding error:nil];
      handle = [NSFileHandle fileHandleForWritingAtPath:kDebugLog];
    }
    [handle seekToEndOfFile];
    [handle writeData:[entry dataUsingEncoding:NSUTF8StringEncoding]];
    [handle closeFile];
  } @catch (NSException *exception) {
  }
}

static NSString *const kSmsBundleID = @"com.apple.MobileSMS";
// Probe channel: the companion posts deliberate probe notifications from
// its debug buttons, which no real user flow ever does, so capturing them
// cannot loop. This lets the whole chain (hook -> deep link -> ingest ->
// upload) be verified on devices without a baseband (e.g. iDroid guests),
// where a real MobileSMS notification can never arrive.
static NSString *const kCompanionBundleID = @"io.github.magisk317.xinyi.relay.ios";

// ---------------------------------------------------------------------------
// Spool + suspended launch (0.4.0, "route A"): app notifications are appended
// as one JSON line to <companion container>/Documents/xinyi-spool.jsonl and
// the companion is launched SUSPENDED (full launch, zero foreground -
// -[SpringBoard launchApplicationWithIdentifier:suspended:], calibrated alive
// on iOS 27.2). The app drains the spool on launch and via a kqueue watch, so
// chatty apps never spam-launch it to the foreground. SMS keeps the proven
// deep-link path untouched; the deep link also remains the fallback when the
// container cannot be resolved or the suspended entry point is gone.
// ---------------------------------------------------------------------------

static NSString *gSpoolPath = nil;  // cached, re-resolved on write failure

static NSString *ResolveCompanionSpool(void) {
  // Data containers live under one of several roots depending on the OS
  // layout: stock iOS keeps them at /var/containers/Data/Application, while
  // iDroid's rootfs only has System there and puts app containers at
  // /private/var/mobile/Containers/Data/Application.
  // SpringBoard is unsandboxed: reading another app's container is fine.
  // The owner bundle id is in the data container's own
  // .com.apple.mobile_container_manager.metadata.plist (MCMMetadataIdentifier).
  NSString *roots[] = {
    @"/private/var/mobile/Containers/Data/Application",
    @"/var/containers/Data/Application",
  };
  for (NSUInteger r = 0; r < sizeof(roots) / sizeof(roots[0]); r++) {
    NSString *root = roots[r];
    NSArray *uuids = [[NSFileManager defaultManager]
        contentsOfDirectoryAtPath:root error:nil];
    for (NSString *uuid in uuids) {
      NSString *meta = [root stringByAppendingFormat:@"/%@/.com.apple.mobile_container_manager.metadata.plist", uuid];
      NSDictionary *md = [NSDictionary dictionaryWithContentsOfFile:meta];
      if (![md[@"MCMMetadataIdentifier"] isEqualToString:kCompanionBundleID]) {
        // Older layouts keep the plist one level deeper.
        meta = [root stringByAppendingFormat:@"/%@/Info/.com.apple.mobile_container_manager.metadata.plist", uuid];
        md = [NSDictionary dictionaryWithContentsOfFile:meta];
        if (![md[@"MCMMetadataIdentifier"] isEqualToString:kCompanionBundleID]) continue;
      }
      NSString *docs = [root stringByAppendingFormat:@"/%@/Documents", uuid];
      if (![[NSFileManager defaultManager] fileExistsAtPath:docs]) {
        [[NSFileManager defaultManager] createDirectoryAtPath:docs
                                  withIntermediateDirectories:YES
                                                 attributes:nil
                                                      error:nil];
      }
      DebugLog([NSString stringWithFormat:@"spool: companion container at %@", root]);
      return [docs stringByAppendingPathComponent:@"xinyi-spool.jsonl"];
    }
  }
  return nil;
}

// Returns YES when the line is durably in the companion's spool.
static BOOL SpoolNotification(NSString *bundle, NSString *title,
                              NSString *body, NSTimeInterval epochSeconds) {
  if (!gSpoolPath) gSpoolPath = ResolveCompanionSpool();
  if (!gSpoolPath) {
    DebugLog(@"spool: companion container not found");
    return NO;
  }
  NSDictionary *entry = @{
    @"kind": @"app",
    @"bundle": bundle ?: @"",
    @"title": title ?: @"",
    @"body": body ?: @"",
    @"at": @(epochSeconds),
  };
  NSError *error = nil;
  NSData *json = [NSJSONSerialization dataWithJSONObject:entry
                                               options:0
                                                 error:&error];
  if (!json) {
    DebugLog([NSString stringWithFormat:@"spool: encode failed %@", error]);
    return NO;
  }
  int fd = open(gSpoolPath.fileSystemRepresentation,
                O_WRONLY | O_APPEND | O_CREAT, 0644);
  if (fd < 0) {
    DebugLog([NSString stringWithFormat:@"spool: open failed errno=%d, retrying resolve", errno]);
    gSpoolPath = ResolveCompanionSpool();
    if (!gSpoolPath) return NO;
    fd = open(gSpoolPath.fileSystemRepresentation,
              O_WRONLY | O_APPEND | O_CREAT, 0644);
    if (fd < 0) {
      DebugLog([NSString stringWithFormat:@"spool: open failed again errno=%d", errno]);
      return NO;
    }
  }
  NSData *line = json;
  NSData *nl = [@"\n" dataUsingEncoding:NSUTF8StringEncoding];
  ssize_t w1 = write(fd, line.bytes, line.length);
  ssize_t w2 = write(fd, nl.bytes, nl.length);
  close(fd);
  BOOL ok = w1 == (ssize_t)line.length && w2 == (ssize_t)nl.length;
  DebugLog([NSString stringWithFormat:@"spool %@: %@ len=%lu",
            ok ? @"written" : @"partial", bundle ?: @"?",
            (unsigned long)line.length]);
  return ok;
}

static BOOL LaunchCompanionSuspended(void) {
  Class sbClass = objc_getClass("SpringBoard");
  SEL sharedSel = sel_registerName("sharedApplication");
  if (!sbClass || ![sbClass respondsToSelector:sharedSel]) {
    DebugLog(@"launch: no SpringBoard singleton");
    return NO;
  }
  id (*shared)(Class, SEL) = (id (*)(Class, SEL))objc_msgSend;
  id sb = shared(sbClass, sharedSel);
  SEL launchSel = sel_registerName("launchApplicationWithIdentifier:suspended:");
  if (!sb || ![sb respondsToSelector:launchSel]) {
    DebugLog(@"launch: launchApplicationWithIdentifier:suspended: gone");
    return NO;
  }
  void (*launch)(id, SEL, id, BOOL) = (void (*)(id, SEL, id, BOOL))objc_msgSend;
  launch(sb, launchSel, kCompanionBundleID, YES);
  DebugLog(@"launch: companion requested suspended");
  return YES;
}

static NSString *PercentEncode(NSString *raw) {
  static NSCharacterSet *allowed = nil;
  static dispatch_once_t once;
  dispatch_once(&once, ^{
    allowed = [NSCharacterSet characterSetWithCharactersInString:
        @"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"];
  });
  return [(raw ?: @"") stringByAddingPercentEncodingWithAllowedCharacters:allowed];
}

static void OpenIngest(NSString *sender, NSString *body, NSTimeInterval epochSeconds,
                       NSString *bundleID) {
  // kind=app marks a non-SMS app notification for the companion: it uploads
  // the row as recordType=app_notify with packageName=bundleID (msgType 1,
  // mirroring the Android NLS vocabulary). kind=sms is implicit: links
  // without the parameter keep the historic SMS semantics.
  BOOL isApp = ![bundleID isEqualToString:kSmsBundleID];
  NSString *urlString = [NSString stringWithFormat:
      isApp
          ? @"xinyi-relay://ingest?kind=app&sender=%@&content=%@&receivedAt=%.0f&bundle=%@"
          : @"xinyi-relay://ingest?sender=%@&content=%@&receivedAt=%.0f",
      PercentEncode(sender), PercentEncode(body), epochSeconds * 1000.0,
      isApp ? PercentEncode(bundleID ?: @"") : @""];
  NSURL *url = [NSURL URLWithString:urlString];
  if (!url) { DebugLog([NSString stringWithFormat:@"no url for %@", urlString]); return; }
  Class workspace = objc_getClass("LSApplicationWorkspace");
  SEL defaultWorkspace = sel_registerName("defaultWorkspace");
  SEL openURL = sel_registerName("openURL:options:completion:");
  if (!workspace || ![workspace respondsToSelector:defaultWorkspace]) {
    DebugLog(@"LSApplicationWorkspace/defaultWorkspace unavailable");
    return;
  }
  id (*getAsClass)(Class, SEL) = (id (*)(Class, SEL))objc_msgSend;
  id ws = getAsClass(workspace, defaultWorkspace);
  if (!ws) return;
  if ([ws respondsToSelector:openURL]) {
    DebugLog([NSString stringWithFormat:@"openURL:options:completion: <- %@", urlString]);
    void (*open)(id, SEL, id, id, id) = (void (*)(id, SEL, id, id, id))objc_msgSend;
    open(ws, openURL, url, @{}, nil);
    return;
  }
  SEL openURLLegacy = sel_registerName("openURL:");
  if ([ws respondsToSelector:openURLLegacy]) {
    DebugLog([NSString stringWithFormat:@"fallback openURL: <- %@", urlString]);
    void (*open1)(id, SEL, id) = (void (*)(id, SEL, id))objc_msgSend;
    open1(ws, openURLLegacy, url);
    return;
  }
  DebugLog(@"no openURL variant on LSApplicationWorkspace");
}

static NSString *KVCString(id object, NSString *key) {
  if (!object) return nil;
  @try {
    id value = [object valueForKey:key];
    if ([value isKindOfClass:NSString.class]) return value;
    if (value) {
      DebugLog([NSString stringWithFormat:@"key %@ on %@ is %@ not a string", key,
                NSStringFromClass([object class]), NSStringFromClass([value class])]);
    }
  } @catch (NSException *exception) {
    DebugLog([NSString stringWithFormat:@"key %@ gone on %@: %@", key,
              NSStringFromClass([object class]), exception.reason]);
  }
  return nil;
}

// iOS 27 renamed the NCNotificationContent.body property. On-device ivar
// inventory (2026-12-20, iOS 27.2 iDroid guest) shows the message text lives
// in _attributedMessage with `message`/`attributedMessage` getters. Try the
// historic key, then the real ones (plain string or attributed), then fall
// back to scanning object ivars whose name suggests message text.
static NSString *StringishValue(id object, NSString *key) {
  if (!object) return nil;
  id value = nil;
  @try {
    value = [object valueForKey:key];
  } @catch (NSException *exception) {
    return nil;
  }
  if ([value isKindOfClass:NSString.class] && [(NSString *)value length]) {
    DebugLog([NSString stringWithFormat:@"body via KVC key %@", key]);
    return value;
  }
  if ([value isKindOfClass:NSAttributedString.class]) {
    NSString *plain = [(NSAttributedString *)value string];
    if (plain.length) {
      DebugLog([NSString stringWithFormat:@"body via attributed KVC key %@", key]);
      return plain;
    }
  }
  return nil;
}

static NSString *BodyFromContent(id content) {
  NSString *body = StringishValue(content, @"body");
  if (body.length) return body;
  for (NSString *key in @[@"message", @"attributedMessage", @"plainBody",
                          @"bodyText"]) {
    body = StringishValue(content, key);
    if (body.length) return body;
  }
  Class cls = [content class];
  unsigned count = 0;
  Ivar *ivars = class_copyIvarList(cls, &count);
  NSMutableString *inventory = [NSMutableString stringWithString:@"ivars: "];
  NSString *found = nil;
  for (unsigned i = 0; ivars && i < count; i++) {
    const char *name = ivar_getName(ivars[i]);
    const char *type = ivar_getTypeEncoding(ivars[i]);
    [inventory appendFormat:@"%s ", name ? name : "?"];
    if (found || !name || !type || type[0] != '@') continue;
    NSString *lower = [@(name) lowercaseString];
    if ([lower containsString:@"body"] || [lower containsString:@"text"] ||
        [lower containsString:@"message"]) {
      id value = object_getIvar(content, ivars[i]);
      if ([value isKindOfClass:NSString.class] && [(NSString *)value length]) {
        found = value;
        DebugLog([NSString stringWithFormat:@"body from ivar %s", name]);
      } else if ([value isKindOfClass:NSAttributedString.class] &&
                 [(NSAttributedString *)value string].length) {
        found = [(NSAttributedString *)value string];
        DebugLog([NSString stringWithFormat:@"body from attributed ivar %s", name]);
      }
    }
  }
  free(ivars);
  DebugLog(inventory);
  if (found) return found;
  unsigned mcount = 0;
  Method *methods = class_copyMethodList(cls, &mcount);
  NSMutableString *sels = [NSMutableString stringWithString:@"methods: "];
  for (unsigned i = 0; methods && i < mcount; i++) {
    NSString *s = NSStringFromSelector(method_getName(methods[i]));
    NSString *lower = s.lowercaseString;
    if ([lower containsString:@"body"] || [lower containsString:@"text"] ||
        [lower containsString:@"message"]) {
      [sels appendFormat:@"%@ ", s];
    }
  }
  free(methods);
  DebugLog(sels);
  return nil;
}

static BOOL IsAppleSystemBundle(NSString *bundleID) {
  static Class workspaceCls = nil;
  static dispatch_once_t once;
  dispatch_once(&once, ^{ workspaceCls = objc_getClass("LSApplicationWorkspace"); });
  SEL all = sel_registerName("allApplications");
  if (workspaceCls && [workspaceCls respondsToSelector:all]) {
    id (*get)(Class, SEL) = (id (*)(Class, SEL))objc_msgSend;
    id ws = get(workspaceCls, sel_registerName("defaultWorkspace"));
    NSArray *apps = ws && [ws respondsToSelector:all] ? get(ws, all) : nil;
    for (id app in apps) {
      NSString *bid = nil;
      @try { bid = [app valueForKey:@"applicationBundleID"]; } @catch (...) {}
      if ([bid isEqualToString:bundleID]) {
        // App proxies live in containers/<UUID>/; a real system app lives in
        // a system path (/System, /Applications, /usr, /private/...).
        NSString *bundlePath = nil;
        @try { bundlePath = [app valueForKey:@"bundlePath"]; } @catch (...) {}
        if (bundlePath.length) {
          return ![bundlePath containsString:@"/Containers/"];
        }
        return YES;
      }
    }
    return NO;  // unknown to LaunchServices: treat as third-party
  }
  // No LaunchServices view: a dotted com.apple.* name is the best signal.
  return [bundleID hasPrefix:@"com.apple."];
}

// Reads an NCNotificationRequest (iOS 13-27 property shape). Returns YES and
// fills the out-params when the request is capturable - an SMS/probe bundle,
// or a third-party app notification that passed IsAppleSystemBundle - and
// carries a body. Every dead end is logged to the debug file: the earlier
// silent `return NO` cost two blind debugging rounds.
static BOOL ExtractFromRequest(id request, NSString **senderOut,
                               NSString **bodyOut, NSTimeInterval *atOut,
                               NSString **bundleOut) {
  if (!request) return NO;
  NSString *bundleID = KVCString(request, @"bundleIdentifier");
  if (bundleID.length == 0) bundleID = KVCString(request, @"sectionIdentifier");
  BOOL isSms = [bundleID isEqualToString:kSmsBundleID] ||
               [bundleID isEqualToString:kCompanionBundleID];
  // App-notification capture scope (0.3.0): non-Apple bundles only. iOS 27
  // iDroid logs proved Apple system apps (Weather, Battery, ControlCenter,
  // DuetCenter...) fire this funnel constantly; capturing them would deep
  // link-launch the companion on every weather refresh.
  if (!isSms && (bundleID.length == 0 || IsAppleSystemBundle(bundleID))) return NO;

  id content = nil;
  @try {
    content = [request valueForKey:@"content"];
  } @catch (NSException *exception) {
    DebugLog([NSString stringWithFormat:@"request.content gone: %@", exception.reason]);
  }
  if (!content) {
    // Fallback shape: some NC builds keep the payload on request.notification.
    @try {
      id notification = [request valueForKey:@"notification"];
      if (notification) content = [notification valueForKey:@"content"];
    } @catch (NSException *exception) {
      DebugLog([NSString stringWithFormat:@"request.notification.content gone: %@",
                exception.reason]);
    }
  }
  DebugLog([NSString stringWithFormat:@"extract: request=%@ content=%@",
            NSStringFromClass([request class]),
            content ? NSStringFromClass([content class]) : @"(none)"]);
  if (!content) return NO;

  NSString *title = KVCString(content, @"title");  // SMS: sender name/number
  NSString *body = BodyFromContent(content);       // SMS: message text
  DebugLog([NSString stringWithFormat:@"extract: title=%lu body=%lu",
            (unsigned long)title.length, (unsigned long)body.length]);
  if (body.length == 0) return NO;

  NSTimeInterval at = [[NSDate date] timeIntervalSince1970];
  @try {
    id date = [request valueForKey:@"date"];
    if ([date isKindOfClass:NSDate.class]) at = [(NSDate *)date timeIntervalSince1970];
  } @catch (NSException *exception) {
    // fall back to "now", already set
  }

  *senderOut = title ?: @"";
  *bodyOut = body;
  *atOut = at;
  *bundleOut = bundleID;
  return YES;
}

static void DeliverCapture(NSString *sender, NSString *body,
                           NSTimeInterval at, NSString *bundle) {
  BOOL smsLike = [bundle isEqualToString:kSmsBundleID] ||
                 [bundle isEqualToString:kCompanionBundleID];
  if (!smsLike) {
    if (SpoolNotification(bundle, sender, body, at)) {
      // If the companion is already running its file watch drains the line;
      // if not this wakes it suspended. Either way no foreground launch.
      if (!LaunchCompanionSuspended()) {
        DebugLog(@"delivery: no suspended entry point; spool waits");
      }
      return;
    }
    DebugLog(@"delivery: spool unavailable, falling back to deep link");
  }
  OpenIngest(sender, body, at, bundle);
}

%group ModernNotification  // iOS ~17+/27: NC stack posts to the banner destination

%hook SBNotificationBannerDestination

- (void)postNotificationRequest:(id)request {
  %orig;
  NSString *observed = KVCString(request, @"bundleIdentifier");
  if (observed.length == 0) observed = KVCString(request, @"sectionIdentifier");
  DebugLog([NSString stringWithFormat:@"banner %@", observed ?: @"(none)"]);
  NSString *sender = nil, *body = nil, *bundle = nil;
  NSTimeInterval at = 0;
  if (ExtractFromRequest(request, &sender, &body, &at, &bundle)) {
    DeliverCapture(sender, body, at, bundle);
  }
}

%end

%end

%group LegacyBulletin  // iOS 13-16: SBBulletin* funnel, kept for older jailbreaks

%hook SBBulletinListController

- (void)addRecord:(id)record {
  %orig;
  id request = nil;
  @try {
    request = [record valueForKey:@"request"];
  } @catch (NSException *exception) {
    NSLog(@"[xinyi-ios-notify] record.shape changed: %@", exception.reason);
    return;
  }
  NSString *sender = nil, *body = nil, *bundle = nil;
  NSTimeInterval at = 0;
  if (ExtractFromRequest(request, &sender, &body, &at, &bundle)) {
    DeliverCapture(sender, body, at, bundle);
  }
}

%end

%end

// The ctor runs at injection time, which is early: the NotificationCenter
// framework classes may not be registered with the ObjC runtime yet, and
// deciding once here would leave the tweak permanently inert (its banner path
// works fine - the hook was just never installed). Re-probe until a funnel
// shows up.
static BOOL gModernInit = NO;
static BOOL gLegacyInit = NO;

static void ProbeFunnel(int attempt) {
  if (!gModernInit && NSClassFromString(@"SBNotificationBannerDestination")) {
    %init(ModernNotification);
    gModernInit = YES;
    DebugLog(@"modern group hooked (SBNotificationBannerDestination)");
  }
  if (gModernInit) return;
  if (!gLegacyInit && NSClassFromString(@"SBBulletinListController")) {
    %init(LegacyBulletin);
    gLegacyInit = YES;
    DebugLog(@"legacy group hooked (SBBulletinListController)");
  }
  if (gLegacyInit) return;
  if (attempt >= 120) {
    DebugLog(@"no known notification funnel appeared; needs re-calibration");
    return;
  }
  dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(0.5 * NSEC_PER_SEC)),
                 dispatch_get_main_queue(), ^{ ProbeFunnel(attempt + 1); });
}

%ctor {
  DebugLog(@"tweak loaded, probing for a notification funnel");
  ProbeFunnel(0);
}
