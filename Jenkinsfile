// Scripted Pipeline, loaded from the trusted main branch by Pipeline script from SCM.
properties([
    disableConcurrentBuilds(),
    parameters([
        choice(name: 'ACTION', choices: ['verify', 'deploy', 'rollback'],
               description: 'verify 仅隔离验证，deploy 验证后发布，rollback 恢复上次应用镜像'),
        string(name: 'NAS_HOST', defaultValue: '', description: '可选，Jenkins 能直连的 NAS IPv4 或主机名，填写后额外验证 HTTP 入口'),
        string(name: 'FRONTEND_PORT', defaultValue: '', description: '留空沿用环境文件或默认 8391'),
        string(name: 'NPM_REGISTRY', defaultValue: '', description: '可选，已信任的 HTTPS npm 源，不含凭据')
    ])
])

def action = params.ACTION ?: 'verify'
def registry = (params.NPM_REGISTRY ?: '').trim()
def port = (params.FRONTEND_PORT ?: '').trim()
def host = (params.NAS_HOST ?: '').trim()

node {
    def verifyTags = false
    timeout(time: 50, unit: 'MINUTES') {
        try {
            stage('Checkout') {
                retry(3) {
                    deleteDir()
                    timeout(time: 8, unit: 'MINUTES') { checkout scm }
                }
                sh 'test "$(git rev-parse HEAD)" = "$(git rev-parse refs/remotes/origin/main)"'
                def revision = sh(script: 'git rev-parse --short=12 HEAD', returnStdout: true).trim()
                def release = "${env.BUILD_NUMBER}-${revision}"
                if (action == 'verify') { release = "verify-${release}" }
                env.BACKEND_IMAGE = "morething-backend:${release}"
                env.FRONTEND_IMAGE = "morething-frontend:${release}"
                verifyTags = action == 'verify'
                currentBuild.displayName = "#${env.BUILD_NUMBER} ${action} ${revision}"
                currentBuild.description = "main · ${release}"
            }
            stage('Validate') {
                if (!(action in ['verify', 'deploy', 'rollback'])) { error '未知发布动作' }
                if (port && (!(port ==~ /[1-9][0-9]{0,4}/) || port.toInteger() > 65535)) { error '端口无效' }
                if (host && !(host ==~ /[a-zA-Z0-9.-]+/)) { error 'NAS_HOST 请填写主机名或 IPv4' }
                if (registry && !(registry ==~ 'https://[a-zA-Z0-9.:-]+(/[a-zA-Z0-9./_-]*)?')) { error 'npm 源格式无效' }
                sh '''
                    docker version
                    docker compose version
                    docker compose config --help | grep -q -- --environment
                    docker compose up --help | grep -q -- --wait-timeout
                    bash -n scripts/deploy.sh
                    bash -n scripts/verify.sh
                '''
            }
            if (action != 'rollback') {
                stage('Build and test') {
                    withEnv(["NPM_REGISTRY=${registry}"]) {
                        sh '''
                            docker build -t "$BACKEND_IMAGE" backend
                            docker build --build-arg NPM_REGISTRY -t "$FRONTEND_IMAGE" frontend
                        '''
                    }
                }
                stage('Isolated startup') {
                    sh 'bash scripts/verify.sh'
                }
            }
            if (action != 'verify') {
                stage(action == 'deploy' ? 'Deploy and check' : 'Restore and check') {
                    withEnv(["NAS_PORT=${port}", "NAS_HOST=${host}", "RELEASE_ACTION=${action}", 'MORETHING_TEST_PROJECT=']) {
                        withCredentials([file(credentialsId: 'morething-production-env', variable: 'MORETHING_ENV_FILE')]) {
                            sh 'bash scripts/deploy.sh "$RELEASE_ACTION" "$MORETHING_ENV_FILE"'
                        }
                    }
                }
            }
        } finally {
            if (verifyTags) {
                sh 'docker image rm "$BACKEND_IMAGE" "$FRONTEND_IMAGE" >/dev/null 2>&1 || true'
            }
            deleteDir()
        }
    }
}
