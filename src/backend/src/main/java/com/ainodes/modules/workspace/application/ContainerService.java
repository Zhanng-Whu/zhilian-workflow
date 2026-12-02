package com.ainodes.modules.workspace.application;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@Service
public class ContainerService {

    private static final Logger log = LoggerFactory.getLogger(ContainerService.class);

    @org.springframework.beans.factory.annotation.Autowired
    private com.ainodes.platform.tenancy.WorkspaceFiles workspaceFiles;
    @org.springframework.beans.factory.annotation.Autowired
    private com.ainodes.platform.tenancy.WorkspaceQuotaService quota;
    @Value("${container.enabled:true}") private boolean enabled;
    @Value("${container.user:1000:1000}") private String containerUser;
    @Value("${container.image-name:ai-workspace}")
    private String imageName;

    @Value("${workspace.root-path:./workspaces}")
    private String workspaceRoot;

    @Value("${container.workspace-volume-name:}")
    private String workspaceVolumeName;

    @Value("${container.network-name:bridge}")
    private String networkName;

    @Value("${container.memory-limit:512m}")
    private String memoryLimit;

    @Value("${container.cpu-limit:1}")
    private String cpuLimit;

    @Value("${container.command-timeout-seconds:60}")
    private int defaultTimeout;

    @Value("${container.command-max-timeout-seconds:300}")
    private int maxTimeout;

    @Value("${container.max-output-length:30000}")
    private int maxOutputLength;

    private final Map<String, String> containerMap = new ConcurrentHashMap<>();

    private boolean dockerAvailable = false;

    @PostConstruct
    public void init() {
        dockerAvailable = enabled && checkDockerAvailable();
        if (!dockerAvailable) {
            log.warn("执行容器未启用或不可用，执行命令将明确失败");
        }
    }

    private boolean checkDockerAvailable() {
        try {
            ProcessBuilder pb = new ProcessBuilder("docker", "info");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            CompletableFuture<byte[]> output = captureOutput(p);
            boolean finished = p.waitFor(5, TimeUnit.SECONDS);
            if (!finished) p.destroyForcibly();
            return finished && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    public void createContainer(String nodeId) {
        if (!dockerAvailable) {
            log.info("Docker 不可用，跳过容器创建: nodeId={}", nodeId);
            return;
        }
        try {
            Path workspacePath = workspaceFiles.directory(nodeId);
            Files.createDirectories(workspacePath);

            List<String> cmd = new ArrayList<>(List.of(
                "docker", "run", "-d",
                "--name", containerName(nodeId)
            ));
            if (workspaceVolumeName != null && !workspaceVolumeName.isBlank()) {
                cmd.add("--mount");
                cmd.add("type=volume,src=" + workspaceVolumeName
                    + ",dst=/workspace,volume-subpath=" + workspaceFiles.volumeSubpath(nodeId));
            } else {
                cmd.add("-v");
                cmd.add(workspacePath + ":/workspace");
            }
            String effectiveNetwork = effectiveNetworkName();
            cmd.addAll(List.of(
                "--network", effectiveNetwork,
                "--security-opt", "no-new-privileges",
                "--label", "cowoker.managed=true",
                "--label", "cowoker.workspace=" + com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId(),
                "--label", "cowoker.node=" + nodeId,
                "--read-only", "--tmpfs", "/tmp:rw,nosuid,nodev,size=128m",
                "--pids-limit", "128", "--user", containerUser,
                "--cap-drop", "ALL",
                "--memory", memoryLimit,
                "--cpus", cpuLimit,
                imageName
            ));

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            CompletableFuture<byte[]> captured = captureOutput(process);
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                destroyContainer(nodeId);
                throw new IllegalStateException("创建容器超时");
            }
            String output = new String(captured.get(5, TimeUnit.SECONDS)).trim();

            if (process.exitValue() == 0) {
                containerMap.put(nodeId, output);
                log.info("容器已创建: nodeId={}, containerId={}, network={}", nodeId,
                    output.substring(0, Math.min(12, output.length())), effectiveNetwork);
            } else {
                log.warn("容器创建失败（可能镜像未构建）: {}", output);
            }
        } catch (Exception e) {
            log.warn("创建容器异常: {}", e.getMessage());
        }
    }

    public void destroyContainer(String nodeId) {
        if (!dockerAvailable) return;
        try {
            String containerName = containerName(nodeId);
            // rm -f sends SIGKILL immediately (no 10 s grace period from docker stop)
            new ProcessBuilder("docker", "rm", "-f", containerName)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD)
                .start().onExit().orTimeout(5, TimeUnit.SECONDS).join();
            containerMap.remove(nodeId);
            log.info("容器已销毁: nodeId={}", nodeId);
        } catch (Exception e) {
            log.warn("销毁容器异常: {}", e.getMessage());
        }
    }

    public String executeCommand(String nodeId, String command, int timeoutSeconds) {
        return executeArguments(nodeId, List.of("bash", "-c", command), timeoutSeconds);
    }

    /** Execute an argument vector directly in the node container without shell interpolation. */
    public String executeArguments(String nodeId, List<String> arguments, int timeoutSeconds) {
        workspaceFiles.directory(nodeId);
        quota.assertStorageCapacity(workspaceFiles.spaceDirectory(), 0);
        if (!dockerAvailable) {
            return "错误：Docker 不可用，无法执行容器网络请求。";
        }
        if (arguments == null || arguments.isEmpty()) return "错误：执行参数不能为空。";

        int timeout = Math.min(Math.max(timeoutSeconds, 1), maxTimeout);
        try {
            String containerName = containerName(nodeId);
            if (!ensureContainerRunning(nodeId)) return "错误：容器未运行，无法执行命令。";

            List<String> cmd = new ArrayList<>(List.of(
                "docker", "exec", "-w", "/workspace", containerName));
            cmd.addAll(arguments);
            Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            CompletableFuture<byte[]> outputFuture = captureOutput(process);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeout);
            try {
                while (!process.waitFor(1, TimeUnit.SECONDS)) {
                    com.ainodes.platform.tenancy.ExecutionFence.check();
                    quota.assertStorageCapacity(workspaceFiles.spaceDirectory(), 0);
                    if (System.nanoTime() > deadline) throw new IllegalStateException("命令执行超时");
                }
                quota.assertStorageCapacity(workspaceFiles.spaceDirectory(), 0);
            } catch (Exception error) {
                process.destroyForcibly();
                destroyContainer(nodeId);
                throw error;
            }
            String output = new String(outputFuture.get(5, TimeUnit.SECONDS));
            if (output.length() > maxOutputLength) {
                output = output.substring(0, maxOutputLength) + "\n...(输出过长，已截断)";
            }
            return "退出码: " + process.exitValue() + "\n" + output;
        } catch (Exception e) {
            return "执行错误: " + e.getMessage();
        } finally {
            // A command owns its process lifetime. Background descendants cannot outlive its quota watchdog.
            destroyContainer(nodeId);
        }
    }

    /**
     * 以容器内 root 身份把 /workspace 改为所有人可读写。
     * 用于修复 execute_command 创建的 root 属主文件/目录，使宿主机后端能 write_file 写入。
     * 返回是否执行成功。
     */
    public boolean fixWorkspacePermissions(String nodeId) {
        if (!dockerAvailable || !isContainerRunning(nodeId)) return false;
        try {
            Process p = new ProcessBuilder(
                "docker", "exec", containerName(nodeId),
                "chmod", "-R", "a+rwX", "/workspace"
            ).redirectErrorStream(true).start();
            return p.waitFor(15, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            log.warn("修复容器工作区权限失败: nodeId={}, error={}", nodeId, e.getMessage());
            return false;
        }
    }

    public boolean isContainerRunning(String nodeId) {
        if (!dockerAvailable) return false;
        try {
            String containerName = containerName(nodeId);
            ProcessBuilder pb = new ProcessBuilder(
                "docker", "inspect", "-f", "{{.State.Running}}", containerName
            );
            Process process = pb.start();
            CompletableFuture<byte[]> captured = captureOutput(process);
            if (!process.waitFor(5, TimeUnit.SECONDS)) { process.destroyForcibly(); return false; }
            String output = new String(captured.get(5, TimeUnit.SECONDS)).trim();
            return "true".equals(output);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean ensureContainerRunning(String nodeId) {
        if (isContainerRunning(nodeId)) {
            if (isContainerUsingConfiguredNetwork(nodeId)) return true;
            log.info("节点容器网络配置已变化，正在重建: nodeId={}, network={}",
                nodeId, effectiveNetworkName());
            destroyContainer(nodeId);
        }
        createContainer(nodeId);
        return isContainerRunning(nodeId);
    }

    private boolean isContainerUsingConfiguredNetwork(String nodeId) {
        try {
            Process process = new ProcessBuilder(
                "docker", "inspect", "-f", "{{.HostConfig.NetworkMode}}", containerName(nodeId))
                .redirectErrorStream(true).start();
            CompletableFuture<byte[]> captured = captureOutput(process);
            if (!process.waitFor(5, TimeUnit.SECONDS)) { process.destroyForcibly(); return false; }
            return process.exitValue() == 0 && effectiveNetworkName().equals(new String(captured.get(5, TimeUnit.SECONDS)).trim());
        } catch (Exception e) {
            return false;
        }
    }

    private CompletableFuture<byte[]> captureOutput(Process process) {
        return CompletableFuture.supplyAsync(() -> {
            try (var input = process.getInputStream()) {
                var captured = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[8192]; int count;
                while ((count = input.read(chunk)) != -1) {
                    int remaining = Math.max(0, Math.max(4096, maxOutputLength * 4) - captured.size());
                    if (remaining > 0) captured.write(chunk, 0, Math.min(count, remaining));
                }
                return captured.toByteArray();
            } catch (IOException error) { throw new IllegalStateException(error); }
        });
    }

    private String effectiveNetworkName() {
        String effectiveNetwork = networkName == null || networkName.isBlank()
            ? "bridge" : networkName.trim();
        if (!effectiveNetwork.matches("[A-Za-z0-9_.-]{1,128}")) {
            throw new IllegalArgumentException("非法容器网络名称: " + effectiveNetwork);
        }
        return effectiveNetwork;
    }

    public boolean isDockerAvailable() {
        return dockerAvailable;
    }

    private String containerName(String nodeId) {
        // Only an already-scoped node or its post-delete cleanup can address this name.
        workspaceFiles.ownedDirectory(nodeId);
        return "ai-node-" + com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId() + "-" + nodeId;
    }
}
