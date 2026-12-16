#!/usr/bin/env bash
#
# 启动「模拟数据导出 Demo」（不依赖数据库）
#   访问 http://localhost:18080/
#
# 用 IDEA 时也可直接运行 DemoApplication#main。
#
set -e
cd "$(dirname "$0")"

MVN="${MVN:-mvn}"

echo "==> 编译 test 源码..."
"$MVN" -o -q test-compile

echo "==> 启动 Demo，访问 http://localhost:18080/ （Ctrl+C 停止）"
exec "$MVN" -o org.codehaus.mojo:exec-maven-plugin:3.6.3:java \
  -Dexec.mainClass=io.github.luozhan.excel.demo.DemoApplication \
  -Dexec.classpathScope=test
