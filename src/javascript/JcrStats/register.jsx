import {registry} from '@jahia/ui-extender';
import {Pie} from '@jahia/moonstone';
import {JcrStatsAdmin} from './JcrStats';
import React from 'react';

export default () => {
    registry.add('adminRoute', 'jcrStats', {
        targets: ['administration-server-systemHealth:998'],
        requiredPermission: 'jcrStatsAdmin',
        icon: <Pie/>,
        label: 'jcr-stats:label.menu_entry',
        isSelectable: true,
        render: () => React.createElement(JcrStatsAdmin)
    });
};
