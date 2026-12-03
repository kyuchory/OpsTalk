#!/bin/bash
# kafka-init 컨테이너가 실행: 토픽 생성 후 종료합니다. (자동 토픽 생성은 꺼 둠)
set -e
BS=kafka:29092
for t in order-events stock-events; do
  /opt/kafka/bin/kafka-topics.sh --bootstrap-server $BS --create --if-not-exists \
    --topic "$t" --partitions 3 --replication-factor 1 \
    --config retention.ms=604800000          # 7일
done
/opt/kafka/bin/kafka-topics.sh --bootstrap-server $BS --list
