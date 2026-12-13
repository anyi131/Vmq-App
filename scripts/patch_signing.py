#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 app/build.gradle 里的 release keystore 指向 CI 解密出来的 ayrjh.jks。"""
import io
import re

PATH = 'app/build.gradle'

s = io.open(PATH, encoding='utf-8').read()

# 只替换 signingConfigs.release 块内的 storeFile
new_store = 'storeFile file("${projectDir}/keystore/ayrjh.jks")'
s2, n = re.subn(r'storeFile\s+file\([^)]*\)', new_store, s, count=1)
if n == 0:
    # 没有 storeFile 行就插一行
    s2 = s.replace('release {', 'release {\n            ' + new_store, 1)
    n = 1
io.open(PATH, 'w', encoding='utf-8').write(s2)

print('patched storeFile occurrences:', n)
start = s2.find('signingConfigs')
end = s2.find('buildTypes')
print(s2[start:end])
