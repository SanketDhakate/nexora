{{- define "infralio.labels" -}}
app.kubernetes.io/name: infralio
app.kubernetes.io/instance: {{ .Release.Name }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
{{- end -}}
{{- define "infralio.secretKey" -}}
secretKeyRef:
  name: {{ .root.Values.existingSecret }}
  key: {{ .key }}
  {{- if .optional }}
  optional: true
  {{- end }}
{{- end -}}
