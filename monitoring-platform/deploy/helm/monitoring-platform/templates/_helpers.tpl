{{/*
Вспомогательные шаблоны. Файлы с именем, начинающимся на подчёркивание, сами объекты не создают:
в них лежат переиспользуемые куски. Вызываются они так:
  include "mp.labels" (dict "root" $ "component" "postgres")
Здесь root это корневой контекст (значения, имя релиза и так далее), component это имя компонента.
*/}}

{{/* Полный набор меток для объектов компонента */}}
{{- define "mp.labels" -}}
helm.sh/chart: {{ printf "%s-%s" .root.Chart.Name .root.Chart.Version }}
app.kubernetes.io/name: {{ .component }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
app.kubernetes.io/part-of: monitoring-platform
app.kubernetes.io/managed-by: {{ .root.Release.Service }}
{{- end }}

{{/*
Метки для выбора подов (selector). Только неизменные: у Deployment и StatefulSet выбор подов после
создания менять нельзя, а метка с версией чарта меняется при каждом обновлении чарта.
*/}}
{{- define "mp.selectorLabels" -}}
app.kubernetes.io/name: {{ .component }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
{{- end }}

{{/*
Метки самого пода: выбор плюс принадлежность платформе. Версии чарта здесь тоже нет: иначе каждое
обновление чарта пересоздавало бы под (изменение шаблона пода приводит к его замене), и база данных
перезапускалась бы без причины.
*/}}
{{- define "mp.podLabels" -}}
{{ include "mp.selectorLabels" . }}
app.kubernetes.io/part-of: monitoring-platform
{{- end }}

{{/* Внешний адрес Keycloak: тот же, что видит браузер, и тот, под которым Keycloak выпускает токены */}}
{{- define "mp.keycloakUrl" -}}
{{ printf "http://%s:%v" .Values.hosts.keycloak .Values.global.edgePort }}
{{- end }}

{{/* Внешний адрес web-ui */}}
{{- define "mp.webUiUrl" -}}
{{ printf "http://%s:%v" .Values.hosts.webUi .Values.global.edgePort }}
{{- end }}

{{/*
ConfigMap из файлов, лежащих в папке чарта. Вызов:
  include "mp.filesConfigMap" (dict "root" $ "component" "grafana" "name" "имя" "glob" "files/папка/*")
Содержимое файлов попадает в ConfigMap как есть, подстановки Helm в нём не выполняются. Это важно:
в дашбордах и правилах Grafana есть свои двойные фигурные скобки (подписи, шаблоны оповещений), и
если бы файлы были внутри шаблона, Helm принял бы их за свои подстановки и сломал.
*/}}
{{- define "mp.filesConfigMap" -}}
apiVersion: v1
kind: ConfigMap
metadata:
  name: {{ .name }}
  labels:
    {{- include "mp.labels" (dict "root" .root "component" .component) | nindent 4 }}
data:
  {{- (.root.Files.Glob .glob).AsConfig | nindent 2 }}
{{- end }}
