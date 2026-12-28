#### Plain-text credentials notification templatization

<div class="divider"></div>
<br/>

Notification subject, message and button support templatization and localization.
The list of available templatization parameters depends on the template type.
See the available types and parameters below:

Available template parameters:

* `count` - number of credentials saved as plain text in fields that support Secret storage;
* `findings` - short list of the places with such credentials, e.g. "Rule node 'Send email' in 'Root Rule Chain', Integration 'MQTT broker' and 3 more".
  Only the first 10 places are listed; credential values are never included.
  The list names rule chains, integrations and other entities, and is not filtered by the recipient's permissions:
  if the rule notifies users who may not see these entities, use `count` only. The "Show all" dialog lists only the places the user can open;
* `tenantId` - id of the tenant;
* `tenantName` - name of the tenant, 'System' for system settings;
* `recipientTitle` - title of the recipient (first and last name if specified, email otherwise);
* `recipientEmail` - email of the recipient;
* `recipientFirstName` - first name of the recipient;
* `recipientLastName` - last name of the recipient;

Parameter names must be wrapped using `${...}`. For example: `${recipientFirstName}`.
You may also modify the value of the parameter with one of the suffixes:

* `upperCase`, for example - `${recipientFirstName:upperCase}`
* `lowerCase`, for example - `${recipientFirstName:lowerCase}`
* `capitalize`, for example - `${recipientFirstName:capitalize}`

To localize the notification, use `translate` suffix: `${some.translation.key:translate}`

For example, if you have a custom translation key `custom.notifications.greetings` with value `Hello, ${recipientFirstName}!`, the template
`${custom.notifications.greetings:translate}` will be transformed to `Hello, John!`. 
The needed locale is taken from recipient's profile settings, using English by default.


<div class="divider"></div>

##### Examples

Let's assume the daily check found two credentials saved as plain text. The following template:

```text
${count} credential(s) are stored as plain text. Move them to Secret storage: ${findings}
{:copy-code}
```

will be transformed to:

```text
2 credential(s) are stored as plain text. Move them to Secret storage: Rule node 'Send email' in 'Root Rule Chain', Mail server settings
```

<br>
<br>
