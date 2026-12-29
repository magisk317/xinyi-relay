// Parity harness: compiled with `-include daemon/main.m`, so XinyiEventId is
// literally the shipped daemon function (main.m's main is renamed away with
// -Dmain=...). Constructor runs at load; vectors are the live backend rows
// id=11/12/13 (NotifyTest bodies carry slash dates).
#import <Foundation/Foundation.h>

__attribute__((constructor)) static void ParityCheck(void) {
  NSString *bundle = @"io.github.magisk317.notiftest";
  NSString *sender = @"\u6d4b\u8bd5\u5e94\u7528";  // 测试应用
  struct {
    NSString *hyphenated;
    long long minute;
    NSString *want;
  } vectors[] = {
    {@"NotifyTest \u901a\u77e5 2026-12-20 02:24:52", 29961744, @"4ed896a8e328e487f8f12fb76b4ffde0"},
    {@"NotifyTest \u901a\u77e5 2026-12-20 02:15:12", 29961735, @"d3c14d98d3f35879388de23023fc1bf8"},
    {@"NotifyTest \u901a\u77e5 2026-12-20 02:09:33", 29961729, @"a469e32b1165297fb5b062fde9ba1e70"},
  };
  int failures = 0;
  for (size_t i = 0; i < 3; i++) {
    NSString *content = [vectors[i].hyphenated stringByReplacingOccurrencesOfString:@"-" withString:@"/"];
    NSString *got = XinyiEventId(YES, bundle, sender, content, vectors[i].minute);
    BOOL ok = [got isEqualToString:vectors[i].want];
    if (!ok) failures++;
    printf("%s %lld -> %s (want %s)\n", ok ? "MATCH" : "FAIL", vectors[i].minute,
           got.UTF8String, vectors[i].want.UTF8String);
  }
  printf(failures ? "PARITY-FAIL\n" : "PARITY-OK\n");
}

#pragma push_macro("main")
#undef main  // -Dmain renamed main.m's; the linker still needs an entry point
int main(void) {
  return 0;  // the constructor above has already run and reported
}
#pragma pop_macro("main")
