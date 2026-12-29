// SPDX-License-Identifier: GPL-3.0-or-later

// xinyiosnotifyd - route B: a root launchd daemon that uploads the companion's
// spool (Documents/xinyi-spool.jsonl) straight to the relay backend, so a
// captured notification still reaches the server when route A (the tweak's
// suspended launch of the companion) does not land: app jetsam'd, the private
// launch entry point gone, a hung relaunch, whatever.
//
// It invents no identity. It moves exactly two files, both inside the
// companion's own container:
//   xinyi-daemon.json  - written by the companion on bind (server base URL +
//                        device token, see companion/DaemonHandoff.swift);
//                        absent means unbound, and there is nothing to do.
//   xinyi-spool.jsonl  - the SAME JSON lines the tweak appends and the app
//                        drains on launch. Event ids are recomputed with the
//                        app's exact formula (XinyiEventId below, byte-identical
//                        to SmsIngest.message in Ingest.swift, verified against
//                        live backend rows), so the backend's
//                        (deviceId, eventId) upsert collapses any case where
//                        both consumers somehow saw the same line.
//
// Spool ownership protocol (shared with companion/Spool.swift since 0.5.2):
//   claim      rename <file> -> <file>.processing-<who>-<epoch>-<rand>
//   ok         unlink the claimed file
//   fail       rename it to <spool>.retry-<epoch> for a later pass
//   abandoned  processing-* (and the legacy ".draining" claim name from
//              0.5.1) older than 5 min, or retry-* older than 2 min, is fair
//              game for either side to re-claim.
// Deference: a spool younger than 60 s is left alone. While route A works the
// app is the primary consumer; the daemon only eats when the app did not.
//
// Rule engine: since 0.5.1 the daemon links the SAME SmsCodeRules KMP
// framework the companion links, so spool rows reach the backend with a
// parity smsCode/recordType even when only the daemon wakes. A build
// without the framework degrades to the 0.5.0 wire (smsCode "").
//
// Runs as root via /var/jb/Library/LaunchDaemons: root bypasses the sandbox
// and the file owner checks on the companion's Documents directory, so the
// rename-based claim works without touching container ownership.

#import <Foundation/Foundation.h>
#import <CommonCrypto/CommonDigest.h>

// Same shared KMP engine as the companion (canImport(SmsCodeRules) pattern):
// built with -F pointing at the iosArm64 releaseFramework when present.
#if __has_include(<SmsCodeRules/SmsCodeRules.h>)
#import <SmsCodeRules/SmsCodeRules.h>
#define XINYI_HAVE_SMSRULES 1
#endif

static NSString *const kCompanionBundleID = @"io.github.magisk317.xinyi.relay.ios";
static NSString *const kSpoolName = @"xinyi-spool.jsonl";
static NSString *const kHandoffName = @"xinyi-daemon.json";
static NSString *const kLogName = @"xinyiosnotifyd.log";

static const NSTimeInterval kDeference = 60;      // ignore a freshly written spool
static const NSTimeInterval kAbandonedClaim = 300; // re-claim stuck claims after
static const NSTimeInterval kRetryAge = 120;       // retry files age back in

static NSString *gDocsPath = nil;

// ---------------------------------------------------------------------------
// Diagnostics: os_log via NSLog plus a file next to the spool, matching the
// project's "one adb read is enough" forensics style (spool-debug.log).
// ---------------------------------------------------------------------------

static NSString *ISO8601(NSTimeInterval secs) {
  static NSDateFormatter *fmt = nil;
  static dispatch_once_t once;
  dispatch_once(&once, ^{
    fmt = [[NSDateFormatter alloc] init];
    fmt.locale = [NSLocale localeWithLocaleIdentifier:@"en_US_POSIX"];
    fmt.timeZone = [NSTimeZone timeZoneForSecondsFromGMT:0];
    fmt.dateFormat = @"yyyy-MM-dd'T'HH:mm:ss'Z'";
  });
  return [fmt stringFromDate:[NSDate dateWithTimeIntervalSince1970:secs]];
}

static void LogLine(NSString *line) {
  NSLog(@"[xinyiosnotifyd] %@", line);
  if (!gDocsPath) {
    return;
  }
  NSString *path = [gDocsPath stringByAppendingPathComponent:kLogName];
  NSString *entry = [NSString stringWithFormat:@"%@ %@\n", ISO8601([NSDate date].timeIntervalSince1970), line];
  NSData *data = [entry dataUsingEncoding:NSUTF8StringEncoding];
  NSFileHandle *handle = [NSFileHandle fileHandleForWritingAtPath:path];
  if (!handle) {
    [data writeToFile:path atomically:NO];
    return;
  }
  @try {
    if ([handle seekToEndOfFile] > 262144) {  // rotate by dropping the old log
      [handle closeFile];
      [[NSFileManager defaultManager] removeItemAtPath:path error:nil];
      [data writeToFile:path atomically:NO];
      return;
    }
    [handle writeData:data];
    [handle closeFile];
  } @catch (NSException *exception) {
    // logging must never take the uploader down
  }
}

// ---------------------------------------------------------------------------
// Container discovery: same scan the tweak's ResolveCompanionSpool runs,
// pointed at Documents instead of the spool file itself.
// ---------------------------------------------------------------------------

static NSString *CompanionDocuments(void) {
  NSString *roots[] = {
    @"/private/var/mobile/Containers/Data/Application",
    @"/var/containers/Data/Application",
  };
  NSFileManager *fm = [NSFileManager defaultManager];
  for (NSUInteger r = 0; r < sizeof(roots) / sizeof(roots[0]); r++) {
    NSString *root = roots[r];
    for (NSString *uuid in [fm contentsOfDirectoryAtPath:root error:nil]) {
      NSString *meta = [root stringByAppendingFormat:@"/%@/.com.apple.mobile_container_manager.metadata.plist", uuid];
      NSDictionary *md = [NSDictionary dictionaryWithContentsOfFile:meta];
      if (![md[@"MCMMetadataIdentifier"] isEqualToString:kCompanionBundleID]) {
        meta = [root stringByAppendingFormat:@"/%@/Info/.com.apple.mobile_container_manager.metadata.plist", uuid];
        md = [NSDictionary dictionaryWithContentsOfFile:meta];
        if (![md[@"MCMMetadataIdentifier"] isEqualToString:kCompanionBundleID]) {
          continue;
        }
      }
      NSString *docs = [root stringByAppendingFormat:@"/%@/Documents", uuid];
      if ([fm fileExistsAtPath:docs]) {
        return docs;
      }
    }
  }
  return nil;
}

// ---------------------------------------------------------------------------
// Spool bookkeeping helpers.
// ---------------------------------------------------------------------------

static NSTimeInterval AgeOf(NSString *path) {
  NSDictionary *attrs = [[NSFileManager defaultManager] attributesOfItemAtPath:path error:nil];
  NSDate *modified = attrs[NSFileModificationDate];
  return modified ? [[NSDate date] timeIntervalSinceDate:modified] : 0;
}

static long long SizeOf(NSString *path) {
  NSDictionary *attrs = [[NSFileManager defaultManager] attributesOfItemAtPath:path error:nil];
  return [attrs[NSFileSize] longLongValue];
}

static BOOL ClaimFile(NSString *path, NSString **claimedOut) {
  NSString *name = [path lastPathComponent];
  NSString *claimName = [NSString stringWithFormat:@"%@.processing-daemon-%lld-%04x",
                         name, (long long)[[NSDate date] timeIntervalSince1970],
                         (unsigned)arc4random_uniform(0xFFFF)];
  NSString *dst = [gDocsPath stringByAppendingPathComponent:claimName];
  NSError *error = nil;
  if (![[NSFileManager defaultManager] moveItemAtPath:path toPath:dst error:&error]) {
    return NO;  // another consumer won the race; not an error
  }
  *claimedOut = dst;
  return YES;
}

// Requeue an unclaimed-name copy of a claimed file after a failed upload.
static void RequeueClaim(NSString *claimedPath) {
  NSString *retry = [gDocsPath stringByAppendingPathComponent:
      [NSString stringWithFormat:@"%@.retry-%lld", kSpoolName, (long long)[[NSDate date] timeIntervalSince1970]]];
  NSError *error = nil;
  if (![[NSFileManager defaultManager] moveItemAtPath:claimedPath toPath:retry error:&error]) {
    LogLine([NSString stringWithFormat:@"requeue failed for %@: %@", claimedPath, error.localizedDescription]);
  }
}

// ---------------------------------------------------------------------------
// Wire construction. Field names and the ISO8601-Z timestamps mirror the
// companion (Backend.swift RecordWire / ISO8601DateFormatter); record types
// follow the Android NLS vocabulary (app_notify = msgType 1).
// ---------------------------------------------------------------------------

/// Byte-identical to SmsIngest.message's dedup id:
///   app rows:  sha256("app\x1F bundle \x1F sender \x1F content \x1F minute")  first 16 bytes
///   sms rows:  sha256("sender \x1F content \x1F minute")                     first 16 bytes
/// (verified 2026-12-20 against backend eventIds of spool and deeplink rows).
static NSString *XinyiEventId(BOOL isApp, NSString *bundle, NSString *sender,
                              NSString *content, long long minute) {
  NSString *material;
  if (isApp) {
    material = [NSString stringWithFormat:@"app\x1f%@\x1f%@\x1f%@\x1f%lld",
                bundle ?: @"", sender ?: @"", content ?: @"", minute];
  } else {
    material = [NSString stringWithFormat:@"%@\x1f%@\x1f%lld",
                sender ?: @"", content ?: @"", minute];
  }
  NSData *utf8 = [material dataUsingEncoding:NSUTF8StringEncoding];
  unsigned char digest[CC_SHA256_DIGEST_LENGTH];
  CC_SHA256(utf8.bytes, (CC_LONG)utf8.length, digest);
  static const char kHex[] = "0123456789abcdef";
  NSMutableString *hex = [NSMutableString stringWithCapacity:32];
  for (int i = 0; i < 16; i++) {  // prefix(16 bytes) like Swift's .prefix(16) on hex pairs
    [hex appendFormat:@"%c%c", kHex[digest[i] >> 4], kHex[digest[i] & 0x0F]];
  }
  return hex;
}

#ifdef XINYI_HAVE_SMSRULES
/// Mirrors Backend.swift: app rows get packageName=bundle and title=sender
/// with sourceKind appNotification; the shared engine decides the code.
static NSString *ExtractSmsCode(BOOL isApp, NSString *bundle, NSString *sender,
                                NSString *body) {
  SCRSmsCodeParseSource *source = [[SCRSmsCodeParseSource alloc]
      initWithPackageName:(isApp && bundle.length > 0) ? bundle : nil
                   sender:sender.length > 0 ? sender : nil
                    title:(isApp && sender.length > 0) ? sender : nil
                channelId:nil
               sourceKind:isApp ? SCRSmsCodeParseSourceKind.appNotification
                                : SCRSmsCodeParseSourceKind.sms];
  return [SCRNotificationSmsCodeRules.shared extractCodeContent:body source:source] ?: @"";
}
#else
static NSString *ExtractSmsCode(BOOL isApp, NSString *bundle, NSString *sender,
                                NSString *body) {
  (void)isApp; (void)bundle; (void)sender; (void)body;
  return @"";  // built without the engine: 0.5.0 wire
}
#endif

/// Parses one claimed spool file into RecordWire dicts; nil on unreadable
/// (caller requeues), empty array means nothing salvageable.
static NSArray *RecordsFromFile(NSString *path, NSUInteger *malformedOut) {
  NSData *raw = [NSData dataWithContentsOfFile:path];
  NSString *text = raw ? [[NSString alloc] initWithData:raw encoding:NSUTF8StringEncoding] : nil;
  if (!text) {
    return nil;
  }
  NSMutableArray *records = [NSMutableArray array];
  NSUInteger malformed = 0;
  for (NSString *line in [text componentsSeparatedByString:@"\n"]) {
    if (line.length == 0) {
      continue;
    }
    NSDictionary *entry = [NSJSONSerialization JSONObjectWithData:[line dataUsingEncoding:NSUTF8StringEncoding]
                                                          options:0 error:nil];
    NSString *body = [entry[@"body"] isKindOfClass:NSString.class] ? entry[@"body"] : nil;
    if (body.length == 0) {
      malformed++;
      continue;
    }
    // Default kind matches SpoolLine: absent = "app".
    BOOL isApp = ![entry[@"kind"] isKindOfClass:NSString.class] || [entry[@"kind"] isEqualToString:@"app"];
    NSString *bundle = [entry[@"bundle"] isKindOfClass:NSString.class] ? entry[@"bundle"] : @"";
    NSString *title = [entry[@"title"] isKindOfClass:NSString.class] ? entry[@"title"] : @"";
    NSTimeInterval at = [entry[@"at"] isKindOfClass:NSNumber.class]
        ? [entry[@"at"] doubleValue]
        : [[NSDate date] timeIntervalSince1970];
    long long minute = (long long)(at / 60.0);  // truncation matches Swift Int()

    NSString *smsCode = ExtractSmsCode(isApp, bundle, title, body);
    NSMutableDictionary *record = [@{
      @"eventId": XinyiEventId(isApp, bundle, title, body, minute),
      @"sender": title,
      @"body": body,
      @"smsCode": smsCode,
      @"callType": @0,
      @"occurredAt": ISO8601(at),
    } mutableCopy];
    if (isApp) {
      record[@"recordType"] = @"app_notify";
      record[@"msgType"] = @1;
      record[@"packageName"] = bundle;
      NSMutableDictionary *metadata = [NSMutableDictionary dictionaryWithObject:@"daemon" forKey:@"source"];
      if (bundle.length > 0) {
        metadata[@"company"] = bundle;  // desktop app badge (RecordMetadata)
      }
      record[@"metadata"] = metadata;
    } else {
      record[@"recordType"] = smsCode.length > 0 ? @"sms_code" : @"sms_plain";
      record[@"msgType"] = @0;
      record[@"packageName"] = @"";
      record[@"metadata"] = @{@"source": @"daemon"};
    }
    [records addObject:record];
  }
  if (malformedOut) {
    *malformedOut = malformed;
  }
  return records;
}

// ---------------------------------------------------------------------------
// Transport. A bundleless launchd job is not subject to App Transport
// Security, so the wiretest http:// base URL works here as-is; production
// bases are https anyway.
// ---------------------------------------------------------------------------

static BOOL PostBatch(NSString *serverBase, NSString *token, NSArray *records,
                      NSInteger *statusOut, NSString **detailOut) {
  while ([serverBase hasSuffix:@"/"]) {
    serverBase = [serverBase substringToIndex:serverBase.length - 1];
  }
  NSURL *url = [NSURL URLWithString:[serverBase stringByAppendingString:@"/api/v1/agent/records:batch"]];
  if (!url) {
    *detailOut = [@"unparsable serverBase: " stringByAppendingString:serverBase];
    return NO;
  }
  NSError *jsonError = nil;
  NSData *body = [NSJSONSerialization dataWithJSONObject:@{@"records": records, @"replaceExisting": @NO}
                                                options:0 error:&jsonError];
  if (!body) {
    *detailOut = jsonError.localizedDescription;
    return NO;
  }
  NSMutableURLRequest *request = [NSMutableURLRequest requestWithURL:url];
  request.HTTPMethod = @"POST";
  [request setValue:@"application/json" forHTTPHeaderField:@"Content-Type"];
  [request setValue:[@"Bearer " stringByAppendingString:token] forHTTPHeaderField:@"Authorization"];
  request.HTTPBody = body;
  request.timeoutInterval = 20;

  __block NSInteger status = -1;
  __block NSData *responseBody = nil;
  __block NSError *requestError = nil;
  dispatch_semaphore_t done = dispatch_semaphore_create(0);
  NSURLSession *session = [NSURLSession sessionWithConfiguration:[NSURLSessionConfiguration ephemeralSessionConfiguration]];
  [[session dataTaskWithRequest:request completionHandler:^(NSData *data, NSURLResponse *response, NSError *error) {
    requestError = error;
    responseBody = data;
    if ([response isKindOfClass:NSHTTPURLResponse.class]) {
      status = ((NSHTTPURLResponse *)response).statusCode;
    }
    dispatch_semaphore_signal(done);
  }] resume];
  if (dispatch_semaphore_wait(done, dispatch_time(DISPATCH_TIME_NOW, (int64_t)(45 * NSEC_PER_SEC))) != 0) {
    [session finishTasksAndInvalidate];
    *statusOut = -1;
    *detailOut = @"upload timed out";
    return NO;
  }
  [session finishTasksAndInvalidate];

  *statusOut = status;
  if (requestError) {
    *detailOut = requestError.localizedDescription;
    return NO;
  }
  if (status < 200 || status >= 300) {
    NSString *text = [[NSString alloc] initWithData:[responseBody subdataWithRange:NSMakeRange(0, MIN(responseBody.length, (NSUInteger)200))]
                                           encoding:NSUTF8StringEncoding];
    *detailOut = [NSString stringWithFormat:@"HTTP %ld %@", (long)status, text ?: @""];
    return NO;
  }
  return YES;
}

// ---------------------------------------------------------------------------
// One pass per launchd invocation (RunAtLoad + StartInterval).
// ---------------------------------------------------------------------------

int main(void) {
  @autoreleasepool {
    gDocsPath = CompanionDocuments();
    if (!gDocsPath) {
      return 0;  // companion not installed (or container gone): nothing to do
    }
    NSFileManager *fm = [NSFileManager defaultManager];

    // Collect work: files a consumer should own by now. Young spool files are
    // left to the app (route A deference, see header).
    NSMutableArray<NSString *> *pending = [NSMutableArray array];
    for (NSString *name in [fm contentsOfDirectoryAtPath:gDocsPath error:nil]) {
      NSString *full = [gDocsPath stringByAppendingPathComponent:name];
      NSTimeInterval age = -1;
      if ([name isEqualToString:kSpoolName]) {
        age = AgeOf(full) >= kDeference ? AgeOf(full) : -1;
      } else if ([name hasPrefix:[kSpoolName stringByAppendingString:@".retry-"]]) {
        age = AgeOf(full) >= kRetryAge ? AgeOf(full) : -1;
      } else if ([name hasPrefix:[kSpoolName stringByAppendingString:@".processing-"]] ||
                 [name isEqualToString:[kSpoolName stringByAppendingString:@".draining"]]) {
        age = AgeOf(full) >= kAbandonedClaim ? AgeOf(full) : -1;
      } else {
        continue;
      }
      if (age >= 0) {
        [pending addObject:full];
      }
    }
    if (pending.count == 0) {
      return 0;  // idle cycle: stay silent in the log
    }

    NSData *handoffData = [NSData dataWithContentsOfFile:[gDocsPath stringByAppendingPathComponent:kHandoffName]];
    NSDictionary *handoff = handoffData ? [NSJSONSerialization JSONObjectWithData:handoffData options:0 error:nil] : nil;
    NSString *serverBase = [handoff[@"serverBase"] isKindOfClass:NSString.class] ? handoff[@"serverBase"] : nil;
    NSString *token = [handoff[@"deviceToken"] isKindOfClass:NSString.class] ? handoff[@"deviceToken"] : nil;
    if (serverBase.length == 0 || token.length == 0) {
      LogLine([NSString stringWithFormat:@"%zu spool file(s) waiting but no usable %@ (app unbound?)",
               pending.count, kHandoffName]);
      return 0;
    }

    for (NSString *path in pending) {
      if (SizeOf(path) == 0) {
        // A zero-byte spool is whatever touched it last leaving an empty
        // append target behind; past the deference window it is safe to drop.
        [fm removeItemAtPath:path error:nil];
        continue;
      }
      NSString *claimed = nil;
      if (!ClaimFile(path, &claimed)) {
        continue;  // the app (or a previous cycle) took it first
      }
      NSUInteger malformed = 0;
      NSArray *records = RecordsFromFile(claimed, &malformed);
      if (!records) {
        LogLine([NSString stringWithFormat:@"cannot read %@, requeued", claimed]);
        RequeueClaim(claimed);
        continue;
      }
      if (records.count == 0) {
        [fm removeItemAtPath:claimed error:nil];
        LogLine([NSString stringWithFormat:@"%@ had no usable lines (%zu malformed), dropped",
                 [claimed lastPathComponent], malformed]);
        continue;
      }
      NSInteger status = -1;
      NSString *detail = nil;
      if (PostBatch(serverBase, token, records, &status, &detail)) {
        [fm removeItemAtPath:claimed error:nil];
        LogLine([NSString stringWithFormat:@"uploaded %zu record(s) from %@%@",
                 records.count, [claimed lastPathComponent],
                 malformed ? [NSString stringWithFormat:@" (%zu malformed)", malformed] : @""]);
      } else {
        RequeueClaim(claimed);
        LogLine([NSString stringWithFormat:@"upload of %@ failed: %@",
                 [claimed lastPathComponent], detail ?: @"unknown"]);
      }
    }
  }
  return 0;
}
