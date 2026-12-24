// 国内可直连的腾讯云 Maven 全代理（同时代理 Maven Central / Google / Gradle Plugin Portal）
// 用 HTTP 规避沙盒 MITM 代理下 Java 客户端的 TLS 证书链问题
pluginManagement {
    repositories {
        maven {
            url = uri("http://mirrors.cloud.tencent.com/nexus/repository/maven-public/")
            isAllowInsecureProtocol = true
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven {
            url = uri("http://mirrors.cloud.tencent.com/nexus/repository/maven-public/")
            isAllowInsecureProtocol = true
        }
    }
}

rootProject.name = "HyperToolbox"
include(":app")
