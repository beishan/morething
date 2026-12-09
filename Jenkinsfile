pipeline {
    agent any
    options {
        disableConcurrentBuilds()
        skipDefaultCheckout()
        timeout(time: 40, unit: 'MINUTES')
    }
    stages {
        stage('Checkout') {
            steps {
                retry(3) {
                    deleteDir()
                    checkout scm
                }
                script {
                    def revision = sh(script: 'git rev-parse --short=12 HEAD', returnStdout: true).trim()
                    env.BACKEND_IMAGE = "morething-backend:${env.BUILD_NUMBER}-${revision}"
                    env.FRONTEND_IMAGE = "morething-frontend:${env.BUILD_NUMBER}-${revision}"
                    currentBuild.description = revision
                }
            }
        }
        stage('Build and Verify') {
            steps {
                sh '''
                    docker compose version
                    docker build --tag "$BACKEND_IMAGE" backend
                    docker build --tag "$FRONTEND_IMAGE" frontend
                '''
            }
        }
        stage('Deploy and Check') {
            steps {
                withCredentials([file(credentialsId: 'morething-production-env', variable: 'MORETHING_ENV_FILE')]) {
                    sh 'bash scripts/deploy.sh "$MORETHING_ENV_FILE"'
                }
            }
        }
    }
}
