{{- define "nexora.labels" -}}
app.kubernetes.io/name: nexora
app.kubernetes.io/instance: {{ .Release.Name }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
{{- end -}}
{{- define "nexora.secretKey" -}}
secretKeyRef:
  name: {{ .root.Values.existingSecret }}
  key: {{ .key }}
  {{- if .optional }}
  optional: true
  {{- end }}
{{- end -}}
