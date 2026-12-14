package com.sunnydoll.helix.util;

import com.sunnydoll.helix.exception.HelixBaseException;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GitAndWorkspaceUtilsTest {

    @Test
    void parseGitHubHttpsAndSshUrls() {
        GitUrlUtils.RepoCoordinates c1 = GitUrlUtils.parseGitHubUrl("https://github.com/sunnydoll/helix.git");
        assertThat(c1.owner()).isEqualTo("sunnydoll");
        assertThat(c1.repo()).isEqualTo("helix");
        assertThat(GitUrlUtils.toHttpsCloneUrl(c1)).isEqualTo("https://github.com/sunnydoll/helix.git");

        GitUrlUtils.RepoCoordinates c2 = GitUrlUtils.parseGitHubUrl("git@github.com:spring-projects/spring-ai.git");
        assertThat(c2.owner()).isEqualTo("spring-projects");
        assertThat(c2.repo()).isEqualTo("spring-ai");

        assertThatThrownBy(() -> GitUrlUtils.parseGitHubUrl("https://invalid.example.com/a/b"))
                .isInstanceOf(HelixBaseException.class);
    }

    @Test
    void workspacePathGuardBlocksTraversalAndGitMetadata() {
        Path root = Path.of("target/test-guard").toAbsolutePath().normalize();
        Path ok = WorkspacePathUtils.resolveSafePath(root, "src/main/java/App.java");
        assertThat(ok.startsWith(root)).isTrue();

        assertThatThrownBy(() -> WorkspacePathUtils.resolveSafePath(root, "../../etc/passwd"))
                .isInstanceOf(HelixBaseException.class);
        assertThatThrownBy(() -> WorkspacePathUtils.resolveSafePath(root, ".git/config"))
                .isInstanceOf(HelixBaseException.class);
    }
}
