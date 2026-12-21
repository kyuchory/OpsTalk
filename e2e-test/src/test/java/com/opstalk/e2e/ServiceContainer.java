package com.opstalk.e2e;

import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/** compose 로 띄운 서비스 컨테이너를 멈췄다 켭니다 (장애 시나리오용). 이 PC 의 docker 명령을 씁니다. */
final class ServiceContainer {

    private final String name;

    /**
     * @param service compose 서비스 이름 (예: stock-service)
     */
    ServiceContainer(String service) {
        this.name = E2ETestBase.env("E2E_COMPOSE_PROJECT", "opstalk") + "-" + service + "-1";
    }

    boolean running() {
        return "healthy".equals(docker("inspect", "-f", "{{.State.Health.Status}}", name))
                && "true".equals(docker("inspect", "-f", "{{.State.Running}}", name));
    }

    void stop() {
        docker("stop", name);
    }

    /** 켜고 healthy 가 될 때까지 기다림. 이미 떠 있으면 그대로 */
    void start() {
        docker("start", name);
        await().atMost(Duration.ofMinutes(3))
                .pollInterval(Duration.ofSeconds(2))
                .until(this::running);
    }

    private static String docker(String... args) {
        String[] command = new String[args.length + 1];
        command[0] = "docker";
        System.arraycopy(args, 0, command, 1, args.length);
        try {
            Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(60, TimeUnit.SECONDS) || p.exitValue() != 0) {
                throw new IllegalStateException(String.join(" ", command) + " 실패: " + out);
            }
            return out.strip();
        } catch (IOException e) {
            throw new IllegalStateException("docker 명령을 실행할 수 없습니다.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
